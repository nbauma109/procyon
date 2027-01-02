/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 * Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
 */

package com.strobel.decompiler.modern;

import org.objectweb.asm.Handle;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

import java.util.*;

import static org.objectweb.asm.Opcodes.*;

/**
 * Recognize compiler-generated serializable-lambda adapters so that javac can
 * regenerate them for our new source lambda sites. SerializedLambda contains
 * implementation names/signatures: old binaries' serialized streams are not
 * interchangeable with those of the recompiled class.
 */
final class LambdaDeserialization {
    static final String ROOT = "$deserializeLambda$";
    static final String DESC = "(Ljava/lang/invoke/SerializedLambda;)Ljava/lang/Object;";
    private static final String SERIALIZED = "java/lang/invoke/SerializedLambda";
    private static final String BAD = "java/lang/IllegalArgumentException";

    private LambdaDeserialization() {}

    static boolean candidate(final MethodNode method) {
        return method.name.startsWith(ROOT) && DESC.equals(method.desc) &&
            (method.access & (ACC_PRIVATE | ACC_STATIC | ACC_SYNTHETIC)) ==
                (ACC_PRIVATE | ACC_STATIC | ACC_SYNTHETIC);
    }

    static Set<MethodNode> recognize(final ClassNode type) {
        final Map<String, MethodNode> adapters = new HashMap<>();
        final Set<Site> actual = new HashSet<>(), recreated = new HashSet<>();
        for (final MethodNode method : type.methods) {
            if (candidate(method)) adapters.put(method.name, method);
            else for (final AbstractInsnNode insn : method.instructions) {
                if (insn instanceof InvokeDynamicInsnNode) {
                    final InvokeDynamicInsnNode indy = (InvokeDynamicInsnNode) insn;
                    if (LambdaLowering.isMetafactory(indy) && LambdaLowering.serializable(indy)) {
                        LambdaLowering.implementation(indy);
                        actual.add(new Site(indy));
                    }
                }
            }
        }
        if (actual.isEmpty() && adapters.isEmpty()) return Collections.emptySet();
        if (actual.isEmpty() || !adapters.containsKey(ROOT)) throw unsupported(type.name);
        final Set<String> implementationNames = new HashSet<>();
        for (final Site site : actual) implementationNames.add(((Handle) site.arguments[1]).getName());
        final Set<String> visited = new HashSet<>();
        final Deque<String> pending = new ArrayDeque<>();
        pending.add(ROOT);
        while (!pending.isEmpty()) {
            final String name = pending.remove();
            if (!visited.add(name)) continue;
            final MethodNode method = adapters.get(name);
            if (method == null || !method.tryCatchBlocks.isEmpty() ||
                (method.access & ~(ACC_PRIVATE | ACC_STATIC | ACC_SYNTHETIC)) != 0 ||
                method.signature != null || !empty(method.exceptions) || !empty(method.visibleAnnotations) ||
                !empty(method.invisibleAnnotations) || !empty(method.visibleTypeAnnotations) ||
                !empty(method.invisibleTypeAnnotations) || method.visibleParameterAnnotations != null ||
                method.invisibleParameterAnnotations != null || !empty(method.attrs))
                throw unsupported(type.name);
            boolean rejects = false;
            final List<AbstractInsnNode> code = new ArrayList<>();
            for (final AbstractInsnNode insn : method.instructions) if (insn.getOpcode() >= 0) code.add(insn);
            if (ROOT.equals(name) && !nameDispatch(code, implementationNames)) throw unsupported(type.name);
            for (int i = 0; i < code.size(); i++) {
                final AbstractInsnNode insn = code.get(i);
                if (insn instanceof InvokeDynamicInsnNode) {
                    final InvokeDynamicInsnNode indy = (InvokeDynamicInsnNode) insn;
                    if (!LambdaLowering.isMetafactory(indy) || !LambdaLowering.serializable(indy) ||
                        !actual.contains(new Site(indy)) || !validatedSite(code, i, indy))
                        throw unsupported(type.name);
                    recreated.add(new Site(indy));
                }
                else if (insn instanceof MethodInsnNode) {
                    final MethodInsnNode call = (MethodInsnNode) insn;
                    if (type.name.equals(call.owner) && adapters.containsKey(call.name) &&
                        DESC.equals(call.desc) && call.getOpcode() == INVOKESTATIC && !ROOT.equals(call.name)) {
                        if (!ROOT.equals(name) || i == 0 || !loadZero(code.get(i - 1)) ||
                            i + 1 >= code.size() || code.get(i + 1).getOpcode() != ARETURN)
                            throw unsupported(type.name);
                        pending.add(call.name);
                    }
                    else if (!permittedCall(call)) throw unsupported(type.name);
                }
                else if (insn instanceof TypeInsnNode) {
                    if (insn.getOpcode() != CHECKCAST &&
                        (insn.getOpcode() != NEW || !BAD.equals(((TypeInsnNode) insn).desc)))
                        throw unsupported(type.name);
                }
                else if (insn instanceof LdcInsnNode) {
                    final Object value = ((LdcInsnNode) insn).cst;
                    if (!(value instanceof String) && !(value instanceof Integer)) throw unsupported(type.name);
                }
                else {
                    switch (insn.getOpcode()) {
                        case ALOAD: case ASTORE: case ILOAD: case ISTORE:
                        case ICONST_M1: case ICONST_0: case ICONST_1: case ICONST_2:
                        case ICONST_3: case ICONST_4: case ICONST_5: case BIPUSH: case SIPUSH:
                        case IFEQ: case IFNE: case IF_ICMPEQ: case IF_ICMPNE: case GOTO:
                        case LOOKUPSWITCH: case TABLESWITCH: case DUP: case ARETURN: break;
                        case ATHROW:
                            if (i < 4 || code.get(i - 4).getOpcode() != NEW ||
                                !BAD.equals(((TypeInsnNode) code.get(i - 4)).desc) ||
                                code.get(i - 3).getOpcode() != DUP ||
                                !(code.get(i - 2) instanceof LdcInsnNode) ||
                                !"Invalid lambda deserialization".equals(((LdcInsnNode) code.get(i - 2)).cst) ||
                                !call(code.get(i - 1), INVOKESPECIAL, BAD, "<init>", "(Ljava/lang/String;)V"))
                                throw unsupported(type.name);
                            rejects = true;
                            break;
                        default: throw unsupported(type.name);
                    }
                }
            }
            if (!rejects) throw unsupported(type.name);
        }
        if (!visited.equals(adapters.keySet()) || !actual.equals(recreated)) throw unsupported(type.name);
        return new HashSet<>(adapters.values());
    }

    private static boolean nameDispatch(final List<AbstractInsnNode> code, final Set<String> names) {
        if (code.size() < 3 || !loadZero(code.get(0)) ||
            !call(code.get(1), INVOKEVIRTUAL, SERIALIZED, "getImplMethodName", "()Ljava/lang/String;") ||
            code.get(2).getOpcode() != ASTORE) return false;
        final Set<Integer> hashes = new HashSet<>();
        for (final String name : names) hashes.add(name.hashCode());
        final Set<String> compared = new HashSet<>();
        boolean hashSwitch = false;
        for (int i = 3; i < code.size(); i++) {
            if (call(code.get(i), INVOKEVIRTUAL, "java/lang/String", "hashCode", "()I")) {
                if (hashSwitch || i + 1 >= code.size()) return false;
                final AbstractInsnNode dispatch = code.get(i + 1);
                final Set<Integer> keys = new HashSet<>();
                if (dispatch instanceof LookupSwitchInsnNode) keys.addAll(((LookupSwitchInsnNode) dispatch).keys);
                else if (dispatch instanceof TableSwitchInsnNode) {
                    final TableSwitchInsnNode table = (TableSwitchInsnNode) dispatch;
                    for (int k = 0; k < table.labels.size(); k++)
                        if (table.labels.get(k) != table.dflt) keys.add(table.min + k);
                }
                else return false;
                if (!hashes.equals(keys)) return false;
                hashSwitch = true;
            }
            if (code.get(i) instanceof LdcInsnNode && i + 2 < code.size() &&
                code.get(i - 1).getOpcode() == ALOAD &&
                ((VarInsnNode) code.get(i - 1)).var == ((VarInsnNode) code.get(2)).var &&
                call(code.get(i + 1), INVOKEVIRTUAL, "java/lang/String", "equals", "(Ljava/lang/Object;)Z") &&
                code.get(i + 2).getOpcode() == IFEQ) {
                final Object value = ((LdcInsnNode) code.get(i)).cst;
                if (!(value instanceof String) || !names.contains(value)) return false;
                compared.add((String) value);
            }
        }
        return hashSwitch && compared.equals(names);
    }

    // Every recreated site must be preceded by the compiler's exact metadata
    // tests and ordered captured-argument loads, followed by ARETURN.
    private static boolean validatedSite(final List<AbstractInsnNode> code, final int at, final InvokeDynamicInsnNode indy) {
        if (at + 1 >= code.size() || code.get(at + 1).getOpcode() != ARETURN) return false;
        final Handle impl = LambdaLowering.implementation(indy);
        int i = at;
        final Type[] args = Type.getArgumentTypes(indy.desc);
        for (int a = args.length - 1; a >= 0; a--) {
            final Type arg = args[a];
            final boolean primitive = arg.getSort() != Type.OBJECT && arg.getSort() != Type.ARRAY;
            if (primitive) {
                final String box = wrapper(arg);
                if (box == null || i < 1 ||
                    !call(code.get(--i), INVOKEVIRTUAL, box, arg.getClassName() + "Value", "()" + arg.getDescriptor()))
                    return false;
                if (!castAt(code, --i, box)) return false;
            }
            else if (!Type.getObjectType("java/lang/Object").equals(arg)) {
                if (!castAt(code, --i, arg.getInternalName())) return false;
            }
            else if (i > 0 && castAt(code, i - 1, "java/lang/Object")) i--;
            if (i < 3 || !call(code.get(--i), INVOKEVIRTUAL, SERIALIZED, "getCapturedArg", "(I)Ljava/lang/Object;") ||
                integer(code.get(--i)) != a || !loadZero(code.get(--i))) return false;
        }
        if (i >= 5 && stringCheck(code, i - 5, "getInstantiatedMethodType", ((Type) indy.bsmArgs[2]).getDescriptor())) {
            if (!forwardFailure(code, i - 1, at)) return false;
            i -= 5;
        }
        final String[] getters = {"getFunctionalInterfaceClass", "getFunctionalInterfaceMethodName",
            "getFunctionalInterfaceMethodSignature", "getImplClass", "getImplMethodSignature"};
        final String[] values = {Type.getReturnType(indy.desc).getInternalName(), indy.name,
            ((Type) indy.bsmArgs[0]).getDescriptor(), impl.getOwner(), impl.getDesc()};
        for (int g = getters.length - 1; g >= 0; g--) {
            i -= 5;
            if (!stringCheck(code, i, getters[g], values[g]) || !forwardFailure(code, i + 4, at)) return false;
        }
        return i >= 4 && loadZero(code.get(i - 4)) &&
            call(code.get(i - 3), INVOKEVIRTUAL, SERIALIZED, "getImplMethodKind", "()I") &&
            integer(code.get(i - 2)) == impl.getTag() && code.get(i - 1).getOpcode() == IF_ICMPNE &&
            forwardFailure(code, i - 1, at);
    }

    private static boolean forwardFailure(final List<AbstractInsnNode> code, final int jump, final int site) {
        AbstractInsnNode target = ((JumpInsnNode) code.get(jump)).label;
        while (target != null && target.getOpcode() < 0) target = target.getNext();
        return code.indexOf(target) > site + 1;
    }

    private static boolean stringCheck(final List<AbstractInsnNode> code, final int i, final String getter, final String value) {
        return i >= 0 && loadZero(code.get(i)) &&
            call(code.get(i + 1), INVOKEVIRTUAL, SERIALIZED, getter, "()Ljava/lang/String;") &&
            code.get(i + 2) instanceof LdcInsnNode && value.equals(((LdcInsnNode) code.get(i + 2)).cst) &&
            (call(code.get(i + 3), INVOKEVIRTUAL, "java/lang/Object", "equals", "(Ljava/lang/Object;)Z") ||
             call(code.get(i + 3), INVOKEVIRTUAL, "java/lang/String", "equals", "(Ljava/lang/Object;)Z")) &&
            code.get(i + 4).getOpcode() == IFEQ;
    }

    private static boolean permittedCall(final MethodInsnNode c) {
        if (c.getOpcode() == INVOKEVIRTUAL && SERIALIZED.equals(c.owner)) {
            if ("getImplMethodKind".equals(c.name)) return "()I".equals(c.desc);
            if ("getCapturedArg".equals(c.name)) return "(I)Ljava/lang/Object;".equals(c.desc);
            return "()Ljava/lang/String;".equals(c.desc) && Arrays.asList("getImplMethodName",
                "getFunctionalInterfaceClass", "getFunctionalInterfaceMethodName", "getFunctionalInterfaceMethodSignature",
                "getImplClass", "getImplMethodSignature", "getInstantiatedMethodType").contains(c.name);
        }
        if (call(c, INVOKEVIRTUAL, "java/lang/String", "hashCode", "()I") ||
            call(c, INVOKEVIRTUAL, "java/lang/String", "equals", "(Ljava/lang/Object;)Z") ||
            call(c, INVOKEVIRTUAL, "java/lang/Object", "equals", "(Ljava/lang/Object;)Z") ||
            call(c, INVOKESPECIAL, BAD, "<init>", "(Ljava/lang/String;)V")) return true;
        for (final Type p : new Type[]{Type.BOOLEAN_TYPE, Type.BYTE_TYPE, Type.CHAR_TYPE, Type.SHORT_TYPE,
            Type.INT_TYPE, Type.LONG_TYPE, Type.FLOAT_TYPE, Type.DOUBLE_TYPE})
            if (call(c, INVOKEVIRTUAL, wrapper(p), p.getClassName() + "Value", "()" + p.getDescriptor())) return true;
        return false;
    }

    private static String wrapper(final Type type) {
        switch (type.getSort()) {
            case Type.BOOLEAN: return "java/lang/Boolean";
            case Type.BYTE: return "java/lang/Byte";
            case Type.CHAR: return "java/lang/Character";
            case Type.SHORT: return "java/lang/Short";
            case Type.INT: return "java/lang/Integer";
            case Type.LONG: return "java/lang/Long";
            case Type.FLOAT: return "java/lang/Float";
            case Type.DOUBLE: return "java/lang/Double";
            default: return null;
        }
    }

    private static boolean loadZero(final AbstractInsnNode insn) {
        return insn.getOpcode() == ALOAD && ((VarInsnNode) insn).var == 0;
    }

    private static boolean castAt(final List<AbstractInsnNode> code, final int i, final String type) {
        return i >= 0 && code.get(i).getOpcode() == CHECKCAST && type.equals(((TypeInsnNode) code.get(i)).desc);
    }

    private static int integer(final AbstractInsnNode insn) {
        if (insn.getOpcode() >= ICONST_M1 && insn.getOpcode() <= ICONST_5) return insn.getOpcode() - ICONST_0;
        if (insn instanceof IntInsnNode) return ((IntInsnNode) insn).operand;
        if (insn instanceof LdcInsnNode && ((LdcInsnNode) insn).cst instanceof Integer) return (Integer) ((LdcInsnNode) insn).cst;
        return Integer.MIN_VALUE;
    }

    private static boolean call(final AbstractInsnNode insn, final int opcode, final String owner, final String name, final String desc) {
        if (!(insn instanceof MethodInsnNode) || insn.getOpcode() != opcode) return false;
        final MethodInsnNode c = (MethodInsnNode) insn;
        return owner.equals(c.owner) && name.equals(c.name) && desc.equals(c.desc);
    }

    private static boolean empty(final Collection<?> values) { return values == null || values.isEmpty(); }
    private static UnsupportedOperationException unsupported(final String name) {
        return new UnsupportedOperationException("Modern engine: unrecognized lambda deserialization adapter in " + name);
    }

    private static final class Site {
        final String name, desc;
        final Handle bootstrap;
        final Object[] arguments;
        Site(final InvokeDynamicInsnNode node) {
            name = node.name; desc = node.desc; bootstrap = node.bsm; arguments = node.bsmArgs;
        }
        @Override public boolean equals(final Object other) {
            if (!(other instanceof Site)) return false;
            final Site site = (Site) other;
            return name.equals(site.name) && desc.equals(site.desc) && bootstrap.equals(site.bootstrap) &&
                Arrays.equals(arguments, site.arguments);
        }
        @Override public int hashCode() { return Objects.hash(name, desc, bootstrap, Arrays.hashCode(arguments)); }
    }
}
