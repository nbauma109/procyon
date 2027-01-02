/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 * Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
 */

package com.strobel.decompiler.modern;

import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;
import java.util.*;
import static org.objectweb.asm.Opcodes.*;

/** Local/anonymous classes which capture the enclosing instance and unmodified
 * enclosing parameters through hidden constructor arguments: a leading enclosing
 * instance and a trailing run of captures, around any arguments written in the
 * source. Prove capture identity from operand sources, not from
 * compiler-generated field names. */
final class CapturedLocalType {
    final ClassNode type;
    final MethodNode enclosing;
    final String sourceBase;
    final boolean anonymous;
    private static final int OUTER = -1;
    /** Origins at or below this index a capture field of the enclosing capturing class. */
    private static final int INHERITED = -2;
    /** Origins from this value copy an enclosing local variable at the allocation. */
    private static final int LOCAL = Integer.MIN_VALUE;
    final CapturedLocalType parentCapture;
    private final List<String> inherited = new ArrayList<>();
    private final String outerSimpleName;
    private final boolean instance;
    private final List<MethodNode> constructors = new ArrayList<>();
    /** Per initializing constructor, the instructions which only bind hidden arguments. */
    private final Map<String, Integer> prefixes = new HashMap<>();
    private final Set<String> delegating = new HashSet<>();
    /** Number of trailing constructor arguments which carry captures. */
    private int trailing;
    private Map<Integer, Integer> origins;
    private final Map<String, Integer> captures = new HashMap<>();
    private final Map<Integer, String> sourceNames = new HashMap<>();

    CapturedLocalType(final ClassNode type, final InnerClassNode entry, final ClassNode parent,
                      final MethodNode enclosing, final CapturedLocalType parentCapture) {
        this.type = type;
        this.parentCapture = parentCapture;
        this.enclosing = enclosing;
        anonymous = entry.innerName == null;
        instance = (enclosing.access & ACC_STATIC) == 0;
        // JDK 8 javac marks anonymous types declared in static methods as
        // ACC_STATIC in InnerClasses; later javac and ECJ use zero.
        final int entryFlags = ACC_FINAL | (anonymous && !instance ? ACC_STATIC : 0);
        final InnerClassNode parentEntry = parent.innerClasses.stream().filter(i -> parent.name.equals(i.name))
            .findFirst().orElse(null);
        outerSimpleName = parentEntry == null ? parent.name.substring(parent.name.lastIndexOf('/') + 1) : parentEntry.innerName;
        // An anonymous enclosing class has no source name; that only matters
        // if the body actually reads it, which sourceReference rejects.
        if (enclosing.name.startsWith("<") || instance && outerSimpleName == null && parentCapture == null ||
            !anonymous && (enclosing.signature != null || type.signature != null) ||
            // Only an anonymous class can stay a subclass without naming it.
            !anonymous && !"java/lang/Object".equals(type.superName) ||
            (!anonymous && !type.interfaces.isEmpty()) || type.interfaces.size() > 1 ||
            (type.access & ~(ACC_SUPER | ACC_FINAL)) != 0 ||
            (entry.access & ~entryFlags) != 0 ||
            type.innerClasses.stream().anyMatch(i -> type.name.equals(i.outerName) ||
                (i.outerName == null && i.name.startsWith(type.name + "$") &&
                    (!anonymous || i.innerName != null))))
            throw unsupported("class shape");
        sourceBase = type.interfaces.isEmpty() ? type.superName : type.interfaces.get(0);
        for (final MethodNode method : type.methods) if ("<init>".equals(method.name)) constructors.add(method);
        if (constructors.isEmpty() || anonymous && constructors.size() != 1) throw unsupported("constructor count");
        int most = Integer.MAX_VALUE;
        for (final MethodNode constructor : constructors) {
            validateConstructor(constructor);
            most = Math.min(most, Type.getArgumentTypes(constructor.desc).length - lead());
        }
        while (most > 0 && !sharedSuffix(most)) most--;
        // Anonymous constructors take nothing from the source unless they pass
        // it on to a superclass. A named class may, so find the longest suffix proven to carry captures only.
        UnsupportedOperationException failure = null;
        for (int count = most; count >= 0; count--) {
            try {
                bind(parent, count);
                failure = null;
                break;
            }
            catch (final UnsupportedOperationException e) {
                if (failure == null) failure = e;
                if (anonymous && "java/lang/Object".equals(type.superName)) break;
            }
        }
        if (failure != null) throw failure;
        for (final FieldNode field : type.fields) {
            if (capture(field.name, field.desc) != null) {
                if ((field.access & ~(ACC_PRIVATE | ACC_SYNTHETIC | ACC_FINAL)) != 0 ||
                    (field.access & (ACC_SYNTHETIC | ACC_FINAL)) != (ACC_SYNTHETIC | ACC_FINAL) ||
                    field.signature != null || field.value != null || !empty(field.visibleAnnotations) ||
                    !empty(field.invisibleAnnotations) || !empty(field.visibleTypeAnnotations) ||
                    !empty(field.invisibleTypeAnnotations) || !empty(field.attrs))
                    throw unsupported("capture field metadata");
            }
            else if ((field.access & ACC_SYNTHETIC) != 0) throw unsupported("unrecognized synthetic field");

        }
        if (type.fields.stream().filter(f -> capture(f.name, f.desc) != null).count() != captures.size())
            throw unsupported("missing capture field");
    }

    private int lead() { return instance ? 1 : 0; }

    private boolean sharedSuffix(final int count) {
        final Type[] first = Type.getArgumentTypes(constructors.get(0).desc);
        for (final MethodNode constructor : constructors) {
            final Type[] parameters = Type.getArgumentTypes(constructor.desc);
            for (int i = 1; i <= count; i++)
                if (!parameters[parameters.length - i].equals(first[first.length - i])) return false;
        }
        return true;
    }

    private void validateConstructor(final MethodNode constructor) {
        if (constructor.access != 0 || !constructor.tryCatchBlocks.isEmpty() || !empty(constructor.exceptions) ||
            !empty(constructor.visibleAnnotations) || !empty(constructor.invisibleAnnotations) ||
            !empty(constructor.visibleTypeAnnotations) || !empty(constructor.invisibleTypeAnnotations) ||
            constructor.visibleParameterAnnotations != null || constructor.invisibleParameterAnnotations != null ||
            !empty(constructor.attrs))
            throw unsupported("constructor metadata");
        final Type[] parameters = Type.getArgumentTypes(constructor.desc);
        if (instance && (parameters.length == 0 ||
            !parameters[0].equals(Type.getObjectType(enclosingName()))))
            throw unsupported("missing enclosing instance argument");
    }

    private String enclosingName() { return type.outerClass; }

    /** Prove that exactly the last <code>count</code> arguments are captures. */
    private void bind(final ClassNode parent, final int count) {
        trailing = count;
        captures.clear();
        prefixes.clear();
        delegating.clear();
        inherited.clear();
        for (final MethodNode constructor : constructors) {
            final Type[] parameters = Type.getArgumentTypes(constructor.desc);
            // Recent javac records the source arguments as the signature.
            if (constructor.signature != null) {
                final StringBuilder source = new StringBuilder("(");
                for (int i = lead(); i < parameters.length - count; i++) source.append(parameters[i].getDescriptor());
                if (!constructor.signature.equals(source.append(")V").toString()))
                    throw unsupported("constructor metadata");
            }
        }
        origins = allocationParameters(parent, enclosing);
        boolean initializes = false;
        for (final MethodNode constructor : constructors) {
            if (bindDelegation(constructor)) continue;
            bindInitializer(constructor);
            initializes = true;
        }
        if (!initializes) throw unsupported("constructor delegation");
    }

    /** The hidden position of an argument: OUTER, a capture ordinal, or null. */
    private Integer hidden(final Type[] parameters, final int argument) {
        if (instance && argument == 0) return OUTER;
        final int ordinal = argument - (parameters.length - trailing);
        return ordinal >= 0 ? ordinal : null;
    }

    private static Map<Integer, Integer> slots(final Type[] parameters) {
        final Map<Integer, Integer> result = new LinkedHashMap<>();
        int slot = 1;
        for (int i = 0; i < parameters.length; i++) {
            result.put(slot, i);
            slot += parameters[i].getSize();
        }
        return result;
    }

    /** this(...) must forward the hidden arguments unchanged. */
    private boolean bindDelegation(final MethodNode constructor) {
        MethodInsnNode target = null;
        for (final AbstractInsnNode instruction : constructor.instructions) {
            if (!(instruction instanceof MethodInsnNode)) continue;
            final MethodInsnNode call = (MethodInsnNode) instruction;
            if (call.getOpcode() == INVOKESPECIAL && type.name.equals(call.owner) && "<init>".equals(call.name)) {
                if (target != null) return false;
                target = call;
            }
        }
        if (target == null) return false;
        final MethodInsnNode call = target;
        if (constructors.stream().noneMatch(c -> c.desc.equals(call.desc))) throw unsupported("constructor delegation");
        final Frame<SourceValue> frame;
        try { frame = new Analyzer<>(new SourceInterpreter()).analyze(type.name, constructor)
            [constructor.instructions.indexOf(call)]; }
        catch (final AnalyzerException e) { throw unsupported("delegation dataflow"); }
        final Type[] parameters = Type.getArgumentTypes(constructor.desc);
        final Type[] forwarded = Type.getArgumentTypes(call.desc);
        if (frame == null || frame.getStackSize() != forwarded.length + 1) throw unsupported("delegation stack");
        final Map<Integer, Integer> own = slots(parameters);
        for (int i = 0; i < forwarded.length; i++) {
            final Integer position = hidden(forwarded, i);
            if (position == null) continue;
            final SourceValue value = frame.getStack(1 + i);
            final AbstractInsnNode source = value.insns.size() == 1 ? value.insns.iterator().next() : null;
            if (!(source instanceof VarInsnNode) || source.getOpcode() != forwarded[i].getOpcode(ILOAD))
                throw unsupported("delegated capture");
            final int local = ((VarInsnNode) source).var;
            final Integer argument = own.get(local);
            if (argument == null || !position.equals(hidden(parameters, argument)) ||
                modified(constructor, local, forwarded[i].getSize()))
                throw unsupported("delegated capture");
        }
        delegating.add(constructor.desc);
        return true;
    }

    private void bindInitializer(final MethodNode constructor) {
        final Type[] parameters = Type.getArgumentTypes(constructor.desc);
        final Map<Integer, Integer> constructorSlots = slots(parameters);
        final BlockBuilder graph = new BlockBuilder(constructor);
        if (graph.starts.isEmpty()) throw unsupported("empty constructor");
        final List<AbstractInsnNode> code = graph.code;
        final int end = graph.end(0);
        boolean superCall = false;
        final Set<Integer> used = new HashSet<>();
        int i = 0;
        boolean checked = false;
        for (; i + 1 < end;) {
            // javac 25 checks the enclosing argument, discarding it here when unused.
            if (instance && !superCall && !checked && i + 4 < end &&
                EnclosingInstance.nullChecked(type, graph, i, end) && code.get(i + 4).getOpcode() == POP) {
                checked = true;
                i += 5;
                continue;
            }
            if (!load(code.get(i), ALOAD, 0)) break;
            final int forwarded = !superCall && anonymous ? superCall(parameters, code, i + 1, end) : -1;
            if (forwarded >= 0) {
                superCall = true;
                i = forwarded + 1;
                continue;
            }
            final AbstractInsnNode second = code.get(i + 1);
            if (!superCall && second instanceof MethodInsnNode) {
                final MethodInsnNode call = (MethodInsnNode) second;
                if (anonymous || call.getOpcode() != INVOKESPECIAL || call.itf ||
                    !"java/lang/Object".equals(call.owner) || !"<init>".equals(call.name) || !"()V".equals(call.desc))
                    throw unsupported("constructor delegation");
                superCall = true;
                i += 2;
                continue;
            }
            // ...or checks it between loading and storing the enclosing field.
            final int check = instance && !superCall && !checked &&
                EnclosingInstance.nullChecked(type, graph, i + 1, end) ? 3 : 0;
            if (i + 2 + check >= end || !(code.get(i + 2 + check) instanceof FieldInsnNode)) break;
            final FieldInsnNode store = (FieldInsnNode) code.get(i + 2 + check);
            if (store.getOpcode() != PUTFIELD || !type.name.equals(store.owner) ||
                type.fields.stream().noneMatch(f -> f.name.equals(store.name) && f.desc.equals(store.desc) &&
                    (f.access & ACC_SYNTHETIC) != 0)) break;
            if (!(second instanceof VarInsnNode)) throw unsupported("capture store");
            final Integer argument = constructorSlots.get(((VarInsnNode) second).var);
            final Integer position = argument == null ? null : hidden(parameters, argument);
            if (position == null || check != 0 && argument != 0 || !used.add(argument) ||
                second.getOpcode() != parameters[argument].getOpcode(ILOAD) ||
                !parameters[argument].getDescriptor().equals(store.desc))
                throw unsupported("capture store");
            final Integer origin = origins.get(position);
            final Integer previous = captures.putIfAbsent(store.name + store.desc, origin);
            if (previous != null && !previous.equals(origin)) throw unsupported("capture store");
            checked |= check != 0;
            i += 3 + check;
        }
        // Recent javac may omit the unused enclosing field. ECJ also omits
        // capture fields for values consumed only during initialization.
        if (!superCall || i >= end) throw unsupported("constructor capture store");
        prefixes.put(constructor.desc, i);
        final int first = i;
        for (final Map.Entry<Integer, Integer> argument : constructorSlots.entrySet()) {
            final int local = argument.getKey(), ordinal = argument.getValue();
            if (hidden(parameters, ordinal) == null) continue;
            if (modified(constructor, local, parameters[ordinal].getSize()))
                throw unsupported("mutable hidden constructor argument");
            if (used.contains(ordinal) || instance && ordinal == 0) continue;
            // Accept a constructor-only binding only if its actual source
            // is an invariant enclosing parameter and it is read in the
            // remaining initializer. Never discard arbitrary arguments.
            final int opcode = parameters[ordinal].getOpcode(ILOAD);
            if (code.subList(first, code.size()).stream().noneMatch(insn -> load(insn, opcode, local)))
                throw unsupported("constructor capture store");
        }
    }

    /** The position of the superclass constructor call, if it receives exactly
     * the source arguments in order; otherwise -1. */
    private int superCall(final Type[] parameters, final List<AbstractInsnNode> code, int at, final int end) {
        final StringBuilder descriptor = new StringBuilder("(");
        int slot = 1;
        for (int i = 0; i < parameters.length; i++) {
            if (hidden(parameters, i) == null) {
                if (at >= end || !load(code.get(at++), parameters[i].getOpcode(ILOAD), slot)) return -1;
                descriptor.append(parameters[i].getDescriptor());
            }
            slot += parameters[i].getSize();
        }
        if (at >= end || !(code.get(at) instanceof MethodInsnNode)) return -1;
        final MethodInsnNode call = (MethodInsnNode) code.get(at);
        return call.getOpcode() == INVOKESPECIAL && !call.itf && type.superName.equals(call.owner) &&
            "<init>".equals(call.name) && call.desc.equals(descriptor.append(")V").toString()) ? at : -1;
    }

    private Map<Integer, Integer> allocationParameters(final ClassNode parent, final MethodNode method) {
        final Type[] enclosingTypes = Type.getArgumentTypes(method.desc);
        final Map<Integer, Integer> enclosingSlots = new HashMap<>();
        final boolean instance = (method.access & ACC_STATIC) == 0;
        int slot = instance ? 1 : 0;
        for (int i = 0; i < enclosingTypes.length; i++) {
            enclosingSlots.put(slot, i);
            slot += enclosingTypes[i].getSize();
        }
        final Frame<SourceValue>[] frames;
        try { frames = new Analyzer<>(new SourceInterpreter()).analyze(parent.name, method); }
        catch (AnalyzerException e) { throw unsupported("allocation dataflow"); }
        final Map<Integer, Integer> mapping = new HashMap<>();
        int allocations = 0;
        for (final AbstractInsnNode instruction : method.instructions) {
            if (!(instruction instanceof MethodInsnNode)) continue;
            final MethodInsnNode call = (MethodInsnNode) instruction;
            if (!type.name.equals(call.owner) || !"<init>".equals(call.name)) continue;
            if (call.getOpcode() != INVOKESPECIAL || call.itf || !constructor(call.desc))
                throw unsupported("allocation descriptor");
            final Type[] parameters = Type.getArgumentTypes(call.desc);
            allocations++;
            final Frame<SourceValue> frame = frames[method.instructions.indexOf(call)];
            if (frame == null || frame.getStackSize() <= parameters.length) throw unsupported("allocation stack");
            for (int i = 0; i < parameters.length; i++) {
                final Integer position = hidden(parameters, i);
                if (position == null) continue;
                final SourceValue value = frame.getStack(frame.getStackSize() - parameters.length + i);
                if (value.insns.size() != 1) throw unsupported("ambiguous capture argument");
                final AbstractInsnNode source = value.insns.iterator().next();
                if (source.getOpcode() == GETFIELD && !(instance && i == 0)) {
                    final Integer previous = mapping.get(position);
                    final int origin = inheritedCapture(parent, method, frames, (FieldInsnNode) source, parameters[i]);
                    if (previous != null && previous != origin) throw unsupported("inconsistent capture sites");
                    mapping.put(position, origin);
                    continue;
                }
                if (!(source instanceof VarInsnNode) || source.getOpcode() != parameters[i].getOpcode(ILOAD))
                    throw unsupported("non-parameter capture");
                final int index = ((VarInsnNode) source).var;
                final Integer argument;
                if (instance && i == 0) {
                    if (index != 0 || !parameters[i].equals(Type.getObjectType(parent.name)) || modified(method, 0, 1))
                        throw unsupported("invalid enclosing receiver");
                    argument = OUTER;
                }
                else if (anonymous && !enclosingSlots.containsKey(index) && index >= (instance ? 1 : 0)) {
                    // The sole allocation passes the local's current value, so
                    // a final copy made there is exactly what the class sees.
                    argument = LOCAL + position;
                }
                else {
                    argument = enclosingSlots.get(index);
                    if (argument == null || !parameters[i].equals(enclosingTypes[argument]) ||
                        modified(method, index, parameters[i].getSize()))
                        throw unsupported("mutable or incompatible capture");
                }
                final Integer previous = mapping.putIfAbsent(position, argument);
                if (previous != null && !previous.equals(argument)) throw unsupported("inconsistent capture sites");
            }
        }
        if (allocations == 0 || anonymous && allocations != 1) throw unsupported("allocation count");
        return mapping;
    }

    /** A nested anonymous class receives an outer capture re-read from the
     * verified capture field of the class which encloses it. */
    private int inheritedCapture(final ClassNode parent, final MethodNode method, final Frame<SourceValue>[] frames,
                                 final FieldInsnNode read, final Type parameter) {
        final Frame<SourceValue> frame = frames[method.instructions.indexOf(read)];
        if (parentCapture == null || !parent.name.equals(read.owner) ||
            parentCapture.capture(read.name, read.desc) == null || !parameter.getDescriptor().equals(read.desc) ||
            frame == null || modified(method, 0, 1))
            throw unsupported("non-parameter capture");
        final SourceValue receiver = frame.getStack(frame.getStackSize() - 1);
        if (receiver.insns.size() != 1 || !load(receiver.insns.iterator().next(), ALOAD, 0))
            throw unsupported("capture receiver");
        final String key = read.name + read.desc;
        if (!inherited.contains(key)) inherited.add(key);
        return INHERITED - inherited.indexOf(key);
    }

    private static boolean modified(final MethodNode method, final int slot, final int width) {
        for (final AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof IincInsnNode) {
                final int index = ((IincInsnNode) instruction).var;
                if (index >= slot && index < slot + width) return true;
            }
            if (instruction instanceof VarInsnNode && instruction.getOpcode() >= ISTORE && instruction.getOpcode() <= ASTORE) {
                final int index = ((VarInsnNode) instruction).var;
                final int size = instruction.getOpcode() == LSTORE || instruction.getOpcode() == DSTORE ? 2 : 1;
                if (index < slot + width && index + size > slot) return true;
            }
        }
        return false;
    }

    boolean constructor(final String descriptor) {
        return constructors.stream().anyMatch(c -> c.desc.equals(descriptor));
    }

    /** Whether a constructor chains to another one with this(...). */
    boolean delegating(final String descriptor) { return delegating.contains(descriptor); }
    int prefix(final String descriptor) { return prefixes.get(descriptor); }
    int leadingArguments() { return lead(); }
    int trailingArguments() { return trailing; }
    boolean hiddenArgument(final String descriptor, final int index) {
        return hidden(Type.getArgumentTypes(descriptor), index) != null;
    }

    boolean owns(final String owner, final MethodNode method) {
        return owner.equals(type.outerClass) && method.name.equals(enclosing.name) && method.desc.equals(enclosing.desc);
    }

    Integer capture(final String name, final String descriptor) { return captures.get(name + descriptor); }
    boolean capturesParameter(final int index) { return origins.containsValue(index); }
    boolean hasCaptures() { return origins.values().stream().anyMatch(i -> i >= 0); }
    String constructorArgument(final String descriptor, final int index) {
        return sourceReference(origins.get(hidden(Type.getArgumentTypes(descriptor), index)));
    }
    boolean unnameableOrigin(final int origin) {
        return origin == OUTER && outerSimpleName == null && parentCapture != null;
    }
    boolean unnameable(final String descriptor, final int index) {
        return unnameableOrigin(origins.get(hidden(Type.getArgumentTypes(descriptor), index)));
    }
    /** The name of the copy to declare before allocation, if this argument needs one. */
    String localCopy(final String descriptor, final int index) {
        final Integer position = hidden(Type.getArgumentTypes(descriptor), index);
        final Integer origin = position == null ? null : origins.get(position);
        return origin == null || !copiesLocal(origin) ? null : sourceReference(origin);
    }
    private static boolean copiesLocal(final int origin) { return origin < LOCAL + 256; }
    String sourceReference(final int index) {
        if (copiesLocal(index)) {
            final String name = "procyonCapturedLocal" + type.name.substring(type.name.lastIndexOf('$') + 1) +
                "_" + (index - LOCAL);
            if (type.fields.stream().anyMatch(f -> f.name.equals(name))) throw unsupported("capture name");
            return name;
        }
        if (index <= INHERITED)
            return parentCapture.sourceReference(parentCapture.captures.get(inherited.get(INHERITED - index)));
        if (index != OUTER) return parameterName(index);
        if (outerSimpleName == null) throw unsupported("anonymous enclosing instance reference");
        return outerSimpleName + ".this";
    }
    void parameterName(final int index, final String name) { sourceNames.put(index, name); }
    String parameterName(final int index) {
        final String name = sourceNames.get(index);
        if (name == null) throw unsupported("unassigned capture source name");
        return name;
    }

    private static boolean load(final AbstractInsnNode instruction, final int opcode, final int index) {
        return instruction instanceof VarInsnNode && instruction.getOpcode() == opcode &&
            ((VarInsnNode) instruction).var == index;
    }

    private static boolean empty(final Collection<?> values) { return values == null || values.isEmpty(); }
    private UnsupportedOperationException unsupported(final String feature) {
        return new UnsupportedOperationException("Modern engine: unsupported local capture " + feature + ": " + type.name);
    }
}
