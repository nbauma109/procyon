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
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Handle;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InnerClassNode;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.objectweb.asm.Opcodes.*;

/** Source names are recovered from InnerClasses, never by splitting binary names on '$'. */
final class JavaTypeNames {
    private final Map<String, InnerClassNode> members = new HashMap<>();
    private final Map<String, EnclosingInstance> enclosingInstances = new HashMap<>();
    private final Map<String, CapturedLocalType> captures = new HashMap<>();
    private final Map<String, String> anonymousBodies = new HashMap<>();

    void addCapture(final CapturedLocalType capture) { captures.put(capture.type.name, capture); }
    CapturedLocalType capture(final String owner) { return captures.get(owner); }
    /** An inherited interface field can hide an enclosing parameter in an
     * anonymous body, even if the class itself declares no such field. Pick
     * names jointly for all capturing declarations of the enclosing method. */
    void verifyCaptureNames() {
        final Map<HandleKey, java.util.List<CapturedLocalType>> groups = new HashMap<>();
        for (final CapturedLocalType capture : captures.values()) {
            final HandleKey key = new HandleKey(capture.type.outerClass, capture.enclosing.name, capture.enclosing.desc);
            groups.computeIfAbsent(key, k -> new java.util.ArrayList<>()).add(capture);
        }
        for (final java.util.List<CapturedLocalType> group : groups.values()) {
            if (group.stream().noneMatch(CapturedLocalType::hasCaptures)) continue;
            final Set<String> occupied = new HashSet<>(), visited = new HashSet<>();
            for (final CapturedLocalType capture : captures.values()) {
                // Nested anonymous bodies also see these parameter names.
                if (!enclosedBy(capture, group)) continue;
                for (final org.objectweb.asm.tree.FieldNode field : capture.type.fields) occupied.add(field.name);
                for (final String iface : capture.type.interfaces) collectCaptureInterfaceFields(iface, visited, occupied);
            }
            final Type[] parameters = Type.getArgumentTypes(group.get(0).enclosing.desc);
            for (int i = 0; i < parameters.length; i++) {
                final int index = i;
                if (group.stream().noneMatch(c -> c.capturesParameter(index))) continue;
                String name = debugName(group.get(0).enclosing, i);
                if (name == null || !occupied.add(name)) {
                    name = "procyonCapturedParameter" + i;
                    while (!occupied.add(name)) name += "$";
                }
                for (final CapturedLocalType capture : group) capture.parameterName(i, name);
            }
        }
    }

    private static boolean enclosedBy(final CapturedLocalType capture, final java.util.List<CapturedLocalType> group) {
        for (CapturedLocalType current = capture; current != null; current = current.parentCapture)
            if (group.contains(current)) return true;
        return false;
    }

    private void collectCaptureInterfaceFields(final String name, final Set<String> visited, final Set<String> occupied) {
        if (!visited.add(name)) return;
        final ClassNode declaration = interfaceDeclaration(name);
        for (final org.objectweb.asm.tree.FieldNode field : declaration.fields) occupied.add(field.name);
        for (final String iface : declaration.interfaces) collectCaptureInterfaceFields(iface, visited, occupied);
    }

    private ClassNode interfaceDeclaration(final String name) {
        ClassNode declaration = classes.get(name);
        if (declaration == null) {
            try {
                byte[] bytes = resolver == null ? null : resolver.load(name);
                if (bytes == null && (name.startsWith("java/") || name.startsWith("javax/"))) {
                    try (java.io.InputStream input = Object.class.getResourceAsStream("/" + name + ".class")) {
                        if (input != null) bytes = ModernDecompiler.read(input);
                    }
                }
                if (bytes == null) throw unsupported("unresolved capture interface", name);
                declaration = new ClassNode();
                new org.objectweb.asm.ClassReader(bytes).accept(declaration,
                    org.objectweb.asm.ClassReader.SKIP_CODE | org.objectweb.asm.ClassReader.SKIP_DEBUG |
                    org.objectweb.asm.ClassReader.SKIP_FRAMES);
            }
            catch (java.io.IOException | IllegalArgumentException e) {
                throw unsupported("unresolved capture interface", name);
            }
        }
        if (!name.equals(declaration.name) || (declaration.access & ACC_INTERFACE) == 0)
            throw unsupported("capture interface metadata", name);
        return declaration;
    }

    /** The supertype of an anonymous class, with its recovered type arguments. */
    String anonymousBase(final CapturedLocalType capture) {
        if (capture.type.signature == null) return javaType(Type.getObjectType(capture.sourceBase));
        if (capture.type.interfaces.isEmpty() && !"java/lang/Object".equals(capture.type.superName)) {
            final DeclaredTypes.ClassDeclaration declaration = DeclaredTypes.declaration(capture.type, this);
            if (!declaration.formals.isEmpty()) throw unsupported("anonymous class signature", capture.type.name);
            return declaration.superclass;
        }
        final MethodSignature.ClassSignature signature = MethodSignature.parseClass(capture.type, this);
        if (!signature.formals.isEmpty() || signature.interfaces.size() != 1)
            throw unsupported("anonymous class signature", capture.type.name);
        return signature.interfaces.get(0);
    }

    /** An exact compiler bridge: cast the arguments, call the same method on
     * this and return its result. Its erasure must come from an interface, so
     * that compiling the source emits it again. */
    boolean regeneratedBridge(final ClassNode type, final MethodNode method) {
        final int visibility = method.access & (ACC_PUBLIC | ACC_PROTECTED);
        if (method.access != (visibility | ACC_BRIDGE | ACC_SYNTHETIC) || visibility == 0 ||
            !method.tryCatchBlocks.isEmpty())
            return false;
        final java.util.List<AbstractInsnNode> code = new BlockBuilder(method).code;
        final Type[] erased = Type.getArgumentTypes(method.desc);
        if (code.isEmpty() || !load(code.get(0), ALOAD, 0)) return false;
        int at = 1, slot = 1;
        final java.util.List<String> casts = new java.util.ArrayList<>();
        for (final Type parameter : erased) {
            if (at >= code.size() || !load(code.get(at++), parameter.getOpcode(ILOAD), slot)) return false;
            String cast = null;
            if (at < code.size() && code.get(at).getOpcode() == CHECKCAST)
                cast = ((org.objectweb.asm.tree.TypeInsnNode) code.get(at++)).desc;
            casts.add(cast);
            slot += parameter.getSize();
        }
        if (at + 2 != code.size() || code.get(at).getOpcode() != INVOKEVIRTUAL ||
            code.get(at + 1).getOpcode() != Type.getReturnType(method.desc).getOpcode(IRETURN)) return false;
        final MethodInsnNode call = (MethodInsnNode) code.get(at);
        if (!type.name.equals(call.owner) || !method.name.equals(call.name) || method.desc.equals(call.desc) ||
            type.methods.stream().noneMatch(m -> m.name.equals(call.name) && m.desc.equals(call.desc) &&
                (m.access & (ACC_BRIDGE | ACC_SYNTHETIC | ACC_STATIC | ACC_PRIVATE)) == 0 &&
                (m.access & (ACC_PUBLIC | ACC_PROTECTED)) == visibility)) return false;
        final Type[] target = Type.getArgumentTypes(call.desc);
        if (target.length != erased.length) return false;
        for (int i = 0; i < erased.length; i++)
            if (casts.get(i) == null ? !erased[i].equals(target[i]) : !Type.getObjectType(casts.get(i)).equals(target[i]))
                return false;
        return inheritedFromClass(type, method) ||
            type.interfaces.stream().anyMatch(i -> declaresMethod(i, method.name, method.desc, new HashSet<>()));
    }

    /** Whether a superclass declares the erased signature which a bridge overrides. */
    private boolean inheritedFromClass(final ClassNode type, final MethodNode method) {
        final Set<String> visited = new HashSet<>();
        for (String owner = type.superName; owner != null && visited.add(owner); ) {
            final ClassNode declaration = load(owner);
            if (declaration == null) return false;
            if (declaration.methods.stream().anyMatch(m -> m.name.equals(method.name) && m.desc.equals(method.desc) &&
                    (m.access & (ACC_PUBLIC | ACC_PROTECTED)) != 0 && (m.access & (ACC_STATIC | ACC_FINAL)) == 0))
                return true;
            owner = declaration.superName;
        }
        return false;
    }

    private static boolean load(final AbstractInsnNode instruction, final int opcode, final int slot) {
        return instruction instanceof VarInsnNode && instruction.getOpcode() == opcode &&
            ((VarInsnNode) instruction).var == slot;
    }

    private boolean declaresMethod(final String owner, final String name, final String desc, final Set<String> visited) {
        if (!visited.add(owner)) return false;
        final ClassNode declaration = interfaceDeclaration(owner);
        return declaration.methods.stream().anyMatch(m -> m.name.equals(name) && m.desc.equals(desc) &&
                (m.access & (ACC_STATIC | ACC_PRIVATE)) == 0) ||
            declaration.interfaces.stream().anyMatch(i -> declaresMethod(i, name, desc, visited));
    }

    void anonymousBody(final String name, final String body) { anonymousBodies.put(name, body); }
    String anonymousBody(final String name) {
        final String body = anonymousBodies.get(name);
        if (body == null) throw unsupported("anonymous body outside enclosing method", name);
        return body;
    }
    java.util.List<String> captureParameterNames(final String owner, final MethodNode method) {
        final java.util.List<String> result = new java.util.ArrayList<>();
        boolean any = false;
        final Type[] parameters = Type.getArgumentTypes(method.desc);
        for (int i = 0; i < parameters.length; i++) {
            final int index = i;
            final CapturedLocalType captured = captures.values().stream()
                .filter(c -> c.owns(owner, method) && c.capturesParameter(index)).findFirst().orElse(null);
            any |= captured != null;
            final String source = captured == null ? debugName(method, i) : captured.parameterName(i);
            result.add(source == null ? "p" + i : source);
        }
        return any && new HashSet<>(result).size() == result.size() ? result : java.util.Collections.emptyList();
    }

    /** The recorded name of a parameter, unless it would obscure a type. */
    private String debugName(final MethodNode method, final int index) {
        if (method.parameters == null || method.parameters.size() != Type.getArgumentTypes(method.desc).length)
            return null;
        final String name = method.parameters.get(index).name;
        if (name == null || !javax.lang.model.SourceVersion.isIdentifier(name) ||
            javax.lang.model.SourceVersion.isKeyword(name) ||
            java.util.Arrays.asList("java", "javax", "jdk", "com", "org", "net").contains(name)) return null;
        for (final String type : classes.keySet())
            for (final String segment : type.split("[/$]"))
                if (segment.equals(name)) return null;
        return name;
    }

    /** The components of a non-generic record of this unit, or null. */
    java.util.List<org.objectweb.asm.tree.RecordComponentNode> recordComponents(final String name) {
        final ClassNode type = classes.get(name);
        return type == null || type.signature != null || (type.access & Opcodes.ACC_RECORD) == 0 ?
            null : type.recordComponents;
    }

    FieldAccessor fieldAccessor(final String owner, final String name, final String descriptor) {
        final ClassNode type = classes.get(owner);
        if (type != null)
            for (final MethodNode method : type.methods)
                if (method.name.equals(name) && method.desc.equals(descriptor)) return FieldAccessor.of(type, method);
        return null;
    }

    MethodInsnNode forwarded(final MethodInsnNode call) {
        final ClassNode type = classes.get(call.owner);
        if (type != null && call.getOpcode() == Opcodes.INVOKESTATIC)
            for (final MethodNode method : type.methods)
                if (method.name.equals(call.name) && method.desc.equals(call.desc))
                    return CompilerHelper.forwarded(type, method);
        return null;
    }

    CompilerHelper.Concatenation concatenationHelper(final MethodInsnNode call) {
        final ClassNode type = classes.get(call.owner);
        if (type != null && call.getOpcode() == Opcodes.INVOKESTATIC)
            for (final MethodNode method : type.methods)
                if (method.name.equals(call.name) && method.desc.equals(call.desc))
                    return CompilerHelper.concatenation(type, method);
        return null;
    }

    /** An anonymous class with no supertype but Object. */
    boolean anonymous(final String name) {
        final CapturedLocalType capture = captures.get(name);
        return capture != null && capture.anonymous;
    }

    boolean plainAnonymous(final Type type) {
        if (type.getSort() != Type.OBJECT) return false;
        final CapturedLocalType capture = captures.get(type.getInternalName());
        return capture != null && capture.anonymous && capture.type.interfaces.isEmpty() &&
            "java/lang/Object".equals(capture.type.superName);
    }

    private final Map<String, ClassNode> classes = new HashMap<>();
    private final Map<String, JavacEnumSwitchMap> switchMaps = new HashMap<>();

    private ModernDecompiler.ClassBytes resolver;

    private final Set<org.objectweb.asm.tree.MethodNode> inlining = new HashSet<>();
    private final Set<String> inlined = new HashSet<>();
    /** Names which the lambdas around an inlined body already declare. */
    final Set<String> lambdaScope = new HashSet<>();

    /** A compiler generated lambda body of the type itself, or null. */
    org.objectweb.asm.tree.MethodNode inlinableHelper(final String owner, final org.objectweb.asm.Handle handle) {
        final ClassNode type = classes.get(owner);
        if (type == null || !owner.equals(handle.getOwner()) || !handle.getName().startsWith("lambda$")) return null;
        for (final org.objectweb.asm.tree.MethodNode method : type.methods)
            if (method.name.equals(handle.getName()) && method.desc.equals(handle.getDesc()) &&
                (method.access & org.objectweb.asm.Opcodes.ACC_SYNTHETIC) != 0) return method;
        return null;
    }

    String superName(final String owner) { return classes.get(owner).superName; }
    boolean beginInlining(final org.objectweb.asm.tree.MethodNode helper) { return inlining.add(helper); }
    void endInlining(final org.objectweb.asm.tree.MethodNode helper) { inlining.remove(helper); }
    void inlined(final org.objectweb.asm.tree.MethodNode helper) { inlined.add(helper.name + helper.desc); }
    boolean wasInlined(final org.objectweb.asm.tree.MethodNode helper) {
        return inlined.contains(helper.name + helper.desc);
    }

    void resolver(final ModernDecompiler.ClassBytes resolver) { this.resolver = resolver; }

    private final Map<String, String> externalNames = new java.util.TreeMap<>();

    /** Write imports for the external names which can safely be shortened. */
    String shortenNames(final String source, final String unit) {
        final Set<String> hidden = new HashSet<>(), visited = new HashSet<>();
        // A member type inherited from a supertype would shadow an import, so
        // every supertype must be known.
        for (final ClassNode type : classes.values()) {
            if (!collectMemberTypes(type.superName, visited, hidden)) return source;
            for (final String iface : type.interfaces)
                if (!collectMemberTypes(iface, visited, hidden)) return source;
        }
        final String packagePrefix = unit.substring(0, unit.lastIndexOf('/') + 1);
        final Set<String> implicit = new HashSet<>();
        for (final Map.Entry<String, String> name : externalNames.entrySet()) {
            final String internal = name.getValue();
            final String owner = internal.substring(0, internal.lastIndexOf('/') + 1);
            final String simple = internal.substring(owner.length());
            // A sibling class of the same name would otherwise take precedence.
            if (owner.equals(packagePrefix) || "java/lang/".equals(owner) && load(packagePrefix + simple) == null)
                implicit.add(name.getKey());
        }
        return ImportShortener.shorten(unqualifyMembers(source, unit, hidden), externalNames.keySet(), hidden, implicit);
    }

    /** Member types of the top level class need no qualification inside it,
     * where nothing else in the unit has the same simple name. */
    private String unqualifyMembers(final String source, final String unit, final Set<String> hidden) {
        final Map<String, Integer> declared = new HashMap<>();
        for (final Map.Entry<String, InnerClassNode> member : members.entrySet())
            if (classes.containsKey(member.getKey()) && member.getValue().innerName != null)
                declared.merge(member.getValue().innerName, 1, Integer::sum);
        // A type variable would take the place of the member type.
        final Set<String> variables = new HashSet<>();
        for (final ClassNode type : classes.values()) {
            formals(type.signature, variables);
            for (final MethodNode method : type.methods) formals(method.signature, variables);
        }
        final Set<String> candidates = new HashSet<>();
        for (final Map.Entry<String, InnerClassNode> member : members.entrySet()) {
            final String simple = member.getValue().innerName;
            if (classes.containsKey(member.getKey()) && unit.equals(member.getValue().outerName) && simple != null &&
                declared.get(simple) == 1 && !hidden.contains(simple) && !variables.contains(simple) && Character.isUpperCase(simple.charAt(0)) &&
                classes.values().stream().noneMatch(t -> t.fields.stream().anyMatch(f -> f.name.equals(simple))))
                candidates.add(simple);
        }
        return ImportShortener.unqualifyMembers(source,
            unit.substring(unit.lastIndexOf('/') + 1), candidates);
    }

    private static void formals(final String signature, final Set<String> names) {
        if (signature == null) return;
        new org.objectweb.asm.signature.SignatureReader(signature).accept(
            new org.objectweb.asm.signature.SignatureVisitor(Opcodes.ASM9) {
                @Override public void visitFormalTypeParameter(final String name) { names.add(name); }
            });
    }

    private boolean collectMemberTypes(final String name, final Set<String> visited, final Set<String> found) {
        // Neither root declares member types, and an older runtime cannot load Record.
        if (name == null || "java/lang/Object".equals(name) || "java/lang/Record".equals(name) ||
            !visited.add(name)) return true;
        final ClassNode node = load(name);
        if (node == null) return false;
        for (final InnerClassNode inner : node.innerClasses)
            if (name.equals(inner.outerName) && inner.innerName != null) found.add(inner.innerName);
        if (!collectMemberTypes(node.superName, visited, found)) return false;
        for (final String iface : node.interfaces)
            if (!collectMemberTypes(iface, visited, found)) return false;
        return true;
    }

    /** Whether the source language converts between these references implicitly. */
    boolean widens(final Type from, final Type to) {
        if (to.equals(from) || "java/lang/Object".equals(to.getInternalName())) return true;
        // Arrays of references are covariant.
        if (from.getSort() == Type.ARRAY && to.getSort() == Type.ARRAY) {
            final Type element = Type.getType(from.getDescriptor().substring(1));
            final Type target = Type.getType(to.getDescriptor().substring(1));
            return StackType.of(element) == StackType.OBJ && StackType.of(target) == StackType.OBJ &&
                widens(element, target);
        }
        return from.getSort() == Type.OBJECT && to.getSort() == Type.OBJECT &&
            extendsType(from.getInternalName(), to.getInternalName(), new HashSet<>());
    }

    /** Whether only one method of the type or its supertypes has this name and arity. */
    boolean soleCandidate(final String owner, final String name, final int arity) {
        final Set<String> descriptors = new HashSet<>();
        return !"<init>".equals(name) && candidates(owner, name, arity, new HashSet<>(), descriptors) &&
            descriptors.size() == 1;
    }

    /** Whether an array of references at this position rules every other overload out. */
    boolean onlyReferenceArrayCandidate(final String owner, final String name, final int arity, final int index) {
        final Set<String> descriptors = new HashSet<>();
        if ("<init>".equals(name) || !candidates(owner, name, arity, new HashSet<>(), descriptors)) return false;
        int applicable = 0;
        for (final String descriptor : descriptors) {
            final Type[] parameters = Type.getArgumentTypes(descriptor + ")V");
            if (parameters.length != arity) return false;
            final Type parameter = parameters[index];
            if (parameter.getSort() == Type.OBJECT ||
                (parameter.getSort() == Type.ARRAY && (parameter.getDimensions() > 1 ||
                    parameter.getElementType().getSort() == Type.OBJECT)))
                applicable++;
        }
        return applicable == 1;
    }

    private boolean candidates(final String type, final String name, final int arity, final Set<String> visited,
                               final Set<String> descriptors) {
        if (type == null || !visited.add(type)) return true;
        final ClassNode node = load(type);
        if (node == null) return false;
        for (final org.objectweb.asm.tree.MethodNode method : node.methods) {
            final int count = Type.getArgumentTypes(method.desc).length;
            if (method.name.equals(name) && (method.access & org.objectweb.asm.Opcodes.ACC_SYNTHETIC) == 0 &&
                (count == arity || (method.access & org.objectweb.asm.Opcodes.ACC_VARARGS) != 0))
                descriptors.add(method.desc.substring(0, method.desc.indexOf(')')));
        }
        for (final String iface : node.interfaces)
            if (!candidates(iface, name, arity, visited, descriptors)) return false;
        return candidates(node.superName, name, arity, visited, descriptors);
    }

    /** Whether {@code Type::name} can only mean the one method: a static
     * method taking every argument, or an instance method of the first. */
    boolean referenceable(final String owner, final String name, final int arity) {
        final Set<String> matches = new HashSet<>();
        return references(owner, name, arity, new HashSet<>(), matches) && matches.size() == 1;
    }

    private boolean references(final String type, final String name, final int arity, final Set<String> visited,
                               final Set<String> matches) {
        if (type == null || !visited.add(type)) return true;
        final ClassNode node = load(type);
        if (node == null) return false;
        for (final org.objectweb.asm.tree.MethodNode method : node.methods) {
            if (!method.name.equals(name) || (method.access & org.objectweb.asm.Opcodes.ACC_SYNTHETIC) != 0) continue;
            if ((method.access & org.objectweb.asm.Opcodes.ACC_VARARGS) != 0) return false;
            final boolean isStatic = (method.access & org.objectweb.asm.Opcodes.ACC_STATIC) != 0;
            if (Type.getArgumentTypes(method.desc).length == (isStatic ? arity : arity - 1))
                matches.add(isStatic + method.desc.substring(0, method.desc.indexOf(')')));
        }
        for (final String iface : node.interfaces)
            if (!references(iface, name, arity, visited, matches)) return false;
        return references(node.superName, name, arity, visited, matches);
    }

    /** Whether a call in the top level class itself needs no qualification. */
    boolean unqualified(final String owner, final String name, final String desc) {
        final ClassNode type = classes.get(owner);
        return type != null && owner.indexOf('$') < 0 && capture(owner) == null && !"yield".equals(name) &&
            type.methods.stream().anyMatch(m -> m.name.equals(name) && m.desc.equals(desc) &&
                // Synthetic helpers may be moved into a class of their own.
                (m.access & (org.objectweb.asm.Opcodes.ACC_STATIC | org.objectweb.asm.Opcodes.ACC_SYNTHETIC)) ==
                    org.objectweb.asm.Opcodes.ACC_STATIC);
    }

    private boolean extendsType(final String name, final String target, final Set<String> visited) {
        if (target.equals(name)) return true;
        if (name == null || !visited.add(name)) return false;
        final ClassNode node = load(name);
        if (node == null) return false;
        for (final String iface : node.interfaces)
            if (extendsType(iface, target, visited)) return true;
        return extendsType(node.superName, target, visited);
    }

    /** Class metadata from the unit, the resolver or the JDK, or null. */
    ClassNode load(final String name) {
        final ClassNode known = classes.get(name);
        if (known != null) return known;
        try {
            byte[] bytes = null;
            // Platform classes cannot be replaced by application classes.
            if (name.startsWith("java/") || name.startsWith("javax/")) {
                try (java.io.InputStream input = Object.class.getResourceAsStream("/" + name + ".class")) {
                    if (input != null) bytes = ModernDecompiler.read(input);
                }
            }
            if (bytes == null && resolver != null) bytes = resolver.load(name);
            if (bytes == null) return null;
            final ClassNode node = new ClassNode();
            new org.objectweb.asm.ClassReader(bytes).accept(node, org.objectweb.asm.ClassReader.SKIP_CODE |
                org.objectweb.asm.ClassReader.SKIP_DEBUG | org.objectweb.asm.ClassReader.SKIP_FRAMES);
            return name.equals(node.name) ? node : null;
        }
        catch (java.io.IOException | IllegalArgumentException unavailable) { return null; }
    }

    /** Establish the source-level resource contract without loading classes
     * or executing their initializers. Missing metadata is not evidence. */
    boolean isAutoCloseable(final String name) {
        return isAutoCloseable(name, new HashSet<String>());
    }

    private boolean isAutoCloseable(final String name, final Set<String> visited) {
        if ("java/lang/AutoCloseable".equals(name) || "java/io/Closeable".equals(name)) return true;
        if (name == null || !visited.add(name)) return false;
        final ClassNode node = load(name);
        if (node == null) return false;
        for (final String iface : node.interfaces)
            if (isAutoCloseable(iface, visited)) return true;
        return isAutoCloseable(node.superName, visited);
    }

    private final Map<String, EnumSwitchTable> switchTables = new HashMap<>();
    void addSwitchTable(final String owner, final EnumSwitchTable table) {
        switchTables.put(owner + "." + table.method.name, table);
    }

    /** Keep the declaration of a table which some code still reads. */
    void readsSwitchTable(final MethodInsnNode call) {
        final EnumSwitchTable table = switchTables.get(call.owner + "." + call.name);
        if (table != null && "()[I".equals(call.desc)) table.used = true;
    }

    /** Whether this instruction loads a compiler's enum switch table. */
    boolean enumSwitchTable(final AbstractInsnNode instruction) {
        if (instruction.getOpcode() == Opcodes.GETSTATIC) {
            final FieldInsnNode field = (FieldInsnNode) instruction;
            final JavacEnumSwitchMap map = switchMaps.get(field.owner);
            return map != null && !map.isLocal() && "[I".equals(field.desc);
        }
        if (instruction.getOpcode() != Opcodes.INVOKESTATIC) return false;
        final MethodInsnNode call = (MethodInsnNode) instruction;
        return "()[I".equals(call.desc) && switchTables.containsKey(call.owner + "." + call.name);
    }

    /** Constant names by the case keys of a table, if it covers this enum. */
    Map<Integer, String> enumSwitchConstants(final AbstractInsnNode table, final String enumOwner) {
        final Map<String, Integer> entries;
        if (table instanceof FieldInsnNode) {
            final FieldInsnNode field = (FieldInsnNode) table;
            entries = switchMaps.get(field.owner).entries(field.name, enumOwner);
        }
        else {
            final MethodInsnNode call = (MethodInsnNode) table;
            final EnumSwitchTable found = switchTables.get(call.owner + "." + call.name);
            entries = enumOwner.equals(found.enumOwner()) ? found.mappings() : null;
        }
        if (entries == null) return null;
        final Map<Integer, String> result = new HashMap<>();
        for (final Map.Entry<String, Integer> entry : entries.entrySet())
            if (result.put(entry.getValue(), entry.getKey()) != null) return null;
        return result;
    }

    /** Constant names by ordinal, for an enum declared in this source unit. */
    Map<Integer, String> enumOrdinals(final String enumOwner) {
        final ClassNode type = classes.get(enumOwner);
        if (type == null || !"java/lang/Enum".equals(type.superName)) return null;
        final Map<Integer, String> result = new HashMap<>();
        for (final FieldNode field : type.fields)
            if ((field.access & Opcodes.ACC_ENUM) != 0) result.put(result.size(), field.name);
        return result;
    }

    void addSwitchMap(final JavacEnumSwitchMap map) { switchMaps.put(map.owner, map); }
    String staticFieldOwner(final org.objectweb.asm.tree.FieldInsnNode field) {
        final JavacEnumSwitchMap map = switchMaps.get(field.owner);
        return map == null ? javaType(Type.getObjectType(field.owner)) : map.target(field, this);
    }

    private static final class ScopedSwitch {
        final String enumOwner, simpleName;
        ScopedSwitch(final String enumOwner, final String simpleName) {
            this.enumOwner = enumOwner; this.simpleName = simpleName;
        }
    }

    private final Map<HandleKey, ScopedSwitch> localSwitchMethods = new HashMap<>();

    void addLocalSwitchMethod(final String owner, final EnumSwitchTable table, final String simpleName) {
        localSwitchMethods.put(new HandleKey(owner, table.method.name, table.method.desc),
            new ScopedSwitch(table.enumOwner(), simpleName));
    }

    private final Map<HandleKey, String> hoistedAccessors = new HashMap<>();

    void hoistAccessor(final String owner, final String name, final String descriptor, final String host) {
        hoistedAccessors.put(new HandleKey(owner, name, descriptor), host);
    }
    boolean hoistedAccessor(final String owner, final String name, final String descriptor) {
        return hoistedAccessors.containsKey(new HandleKey(owner, name, descriptor));
    }

    String staticMethodOwner(final MethodInsnNode method) {
        final String host = hoistedAccessors.get(new HandleKey(method.owner, method.name, method.desc));
        if (host != null) return javaType(Type.getObjectType(host));
        final ScopedSwitch table = localSwitchMethods.get(new HandleKey(method.owner, method.name, method.desc));
        if (table == null) return javaType(Type.getObjectType(method.owner));
        javaType(Type.getObjectType(table.enumOwner)); // verify lexical scope
        return table.simpleName;
    }

    private final Map<String, String> localTypes = new HashMap<>();
    private Set<String> localScope = java.util.Collections.emptySet();

    void addLocalType(final String name, final String simpleName) { localTypes.put(name, simpleName); }
    boolean isLocalType(final String name) { return localTypes.containsKey(name); }

    void validateLocalScope(final Type type) {
        final Type element = type.getSort() == Type.ARRAY ? type.getElementType() : type;
        if (element.getSort() == Type.OBJECT && isLocalType(element.getInternalName()) &&
            !localScope.contains(element.getInternalName()))
            throw unsupported("out-of-scope local type", element.getInternalName());
    }
    Set<String> localScope(final Set<String> scope) {
        final Set<String> previous = localScope;
        localScope = scope;
        return previous;
    }
    private final Map<HandleKey, String> helpers = new HashMap<>();
    private final Set<HandleKey> instanceBridges = new HashSet<>();
    private final Set<HandleKey> staticizedInterfaceHelpers = new HashSet<>();
    private final Set<MethodNode> interfaceReceiverHelpers = new HashSet<>();
    private final Set<MethodNode> deserializationAdapters = new HashSet<>();
    private final Set<HandleKey> deserializationKeys = new HashSet<>();

    private static final class HandleKey {
        final String owner, name, desc;
        HandleKey(final String owner, final String name, final String desc) {
            this.owner = owner; this.name = name; this.desc = desc;
        }
        @Override public boolean equals(final Object other) {
            if (!(other instanceof HandleKey)) return false;
            final HandleKey key = (HandleKey) other;
            return owner.equals(key.owner) && name.equals(key.name) && desc.equals(key.desc);
        }
        @Override public int hashCode() { return java.util.Objects.hash(owner, name, desc); }
    }

    // Only methods actually named by LambdaMetafactory are admitted as synthetic
    // helpers. Rename them to avoid colliding with javac's own lambda$ methods.
    void prepareLambdaHelpers() {
        for (final ClassNode type : classes.values()) {
            for (final MethodNode method : LambdaDeserialization.recognize(type)) {
                deserializationAdapters.add(method);
                deserializationKeys.add(new HandleKey(type.name, method.name, method.desc));
            }
        }
        final Set<HandleKey> referenced = new HashSet<>();
        final Set<String> used = new HashSet<>();
        for (final ClassNode type : classes.values()) {
            for (final MethodNode method : type.methods) {
                used.add(method.name);
                if (deserializationAdapters.contains(method)) continue;
                for (final AbstractInsnNode instruction : method.instructions) {
                    if (instruction instanceof MethodInsnNode) {
                        final MethodInsnNode call = (MethodInsnNode) instruction;
                        rejectDeserializationReference(call.owner, call.name, call.desc);
                    }
                    if (instruction instanceof org.objectweb.asm.tree.LdcInsnNode)
                        rejectDeserializationReference(((org.objectweb.asm.tree.LdcInsnNode) instruction).cst);
                    if (!(instruction instanceof InvokeDynamicInsnNode)) continue;
                    final InvokeDynamicInsnNode indy = (InvokeDynamicInsnNode) instruction;
                    rejectDeserializationReference(indy.bsm);
                    for (final Object argument : indy.bsmArgs) rejectDeserializationReference(argument);
                    if (LambdaLowering.isMetafactory(indy)) {
                        final Handle h = LambdaLowering.implementation(indy);
                        referenced.add(new HandleKey(h.getOwner(), h.getName(), h.getDesc()));
                    }
                }
            }
        }
        int index = 0;
        // Sorting is independent of the order in which the class loader supplied members.
        final java.util.List<String> owners = new java.util.ArrayList<>(classes.keySet());
        java.util.Collections.sort(owners);
        for (final String owner : owners) {
            for (final MethodNode method : classes.get(owner).methods) {
                final HandleKey key = new HandleKey(owner, method.name, method.desc);
                if ((method.access & org.objectweb.asm.Opcodes.ACC_SYNTHETIC) == 0 || !referenced.contains(key)) continue;
                String name;
                do { name = "procyonLambdaBody" + index++; } while (!used.add(name));
                helpers.put(key, name);
                // ECJ may implement super::method with a static synthetic shim
                // taking the receiver as argument zero. Its exact ALOAD 0 /
                // invokespecial / return body is also valid as an instance method.
                final ClassNode declaration = classes.get(owner);
                if ((declaration.access & ACC_INTERFACE) != 0 && declaration.version < V9 &&
                    (method.access & ACC_PRIVATE) != 0) {
                    if ((method.access & ~(ACC_PRIVATE | ACC_STATIC | ACC_SYNTHETIC | ACC_STRICT)) != 0 ||
                        method.signature != null) throw unsupported("Java 8 private interface lambda helper", method.name);
                    if ((method.access & ACC_STATIC) == 0) {
                        final Type[] original = Type.getArgumentTypes(method.desc);
                        final Type[] arguments = new Type[original.length + 1];
                        arguments[0] = Type.getObjectType(owner);
                        System.arraycopy(original, 0, arguments, 1, original.length);
                        final String staticDesc = Type.getMethodDescriptor(Type.getReturnType(method.desc), arguments);
                        for (final MethodNode other : declaration.methods)
                            if (other != method && other.name.equals(method.name) && other.desc.equals(staticDesc))
                                throw unsupported("interface helper descriptor collision", method.name);
                        staticizedInterfaceHelpers.add(key);
                        interfaceReceiverHelpers.add(method);
                        method.desc = staticDesc;
                        helpers.put(new HandleKey(owner, method.name, method.desc), name);
                    }
                    // Java 8 source has no private interface methods. Keep the
                    // implementation non-virtual via a generated static method.
                    method.access = (method.access & ~ACC_PRIVATE) | ACC_PUBLIC | ACC_STATIC;
                }
                else if (superBridge(declaration, method)) {
                    instanceBridges.add(key);
                    method.desc = Type.getMethodDescriptor(Type.getReturnType(method.desc));
                    method.access = (method.access & ~ACC_STATIC) | ACC_PRIVATE;
                    helpers.put(new HandleKey(owner, method.name, method.desc), name);
                }
            }
        }
    }

    private void rejectDeserializationReference(final Object value) {
        if (value instanceof Handle) {
            final Handle h = (Handle) value;
            rejectDeserializationReference(h.getOwner(), h.getName(), h.getDesc());
            if (capture(h.getOwner()) != null) throw unsupported("handle to captured local type", h.getName());
            final EnclosingInstance member = enclosingInstance(h.getOwner());
            if (member != null && member.accessor(h.getName(), h.getDesc()))
                throw unsupported("handle to enclosing instance accessor", h.getName());
        }
        else if (value instanceof org.objectweb.asm.ConstantDynamic) {
            final org.objectweb.asm.ConstantDynamic constant = (org.objectweb.asm.ConstantDynamic) value;
            rejectDeserializationReference(constant.getBootstrapMethod());
            for (int i = 0; i < constant.getBootstrapMethodArgumentCount(); i++)
                rejectDeserializationReference(constant.getBootstrapMethodArgument(i));
        }
    }

    private void rejectDeserializationReference(final String owner, final String name, final String desc) {
        if (deserializationKeys.contains(new HandleKey(owner, name, desc)))
            throw unsupported("explicit reference to lambda deserialization adapter", name);
    }

    boolean deserializationAdapter(final MethodNode method) { return deserializationAdapters.contains(method); }

    boolean interfaceReceiverHelper(final MethodNode method) { return interfaceReceiverHelpers.contains(method); }

    boolean staticizedInterfaceHelper(final String owner, final String name, final String desc) {
        return staticizedInterfaceHelpers.contains(new HandleKey(owner, name, desc));
    }

    private static boolean superBridge(final ClassNode type, final MethodNode method) {
        final Type[] arguments = Type.getArgumentTypes(method.desc);
        if ((method.access & ACC_STATIC) == 0 ||
            (method.access & ~(ACC_STATIC | ACC_SYNTHETIC | ACC_PRIVATE | ACC_PUBLIC | ACC_PROTECTED)) != 0 ||
            arguments.length != 1 || !Type.getObjectType(type.name).equals(arguments[0]) || method.signature != null ||
            !method.tryCatchBlocks.isEmpty()) return false;
        final String instanceDesc = Type.getMethodDescriptor(Type.getReturnType(method.desc));
        for (final MethodNode other : type.methods)
            if (other != method && other.name.equals(method.name) && other.desc.equals(instanceDesc)) return false;
        final java.util.List<AbstractInsnNode> code = new java.util.ArrayList<>();
        for (final AbstractInsnNode insn : method.instructions) if (insn.getOpcode() >= 0) code.add(insn);
        if (code.size() != 3 || !(code.get(0) instanceof VarInsnNode) || code.get(0).getOpcode() != ALOAD ||
            ((VarInsnNode) code.get(0)).var != 0 || code.get(1).getOpcode() != INVOKESPECIAL ||
            !(code.get(1) instanceof MethodInsnNode)) return false;
        final MethodInsnNode call = (MethodInsnNode) code.get(1);
        final Type result = Type.getReturnType(method.desc);
        return type.superName.equals(call.owner) && !"<init>".equals(call.name) &&
            Type.getMethodDescriptor(result).equals(call.desc) && code.get(2).getOpcode() == result.getOpcode(IRETURN);
    }

    boolean instanceBridge(final String owner, final String name, final String desc) {
        return instanceBridges.contains(new HandleKey(owner, name, desc));
    }

    boolean lambdaHelper(final String owner, final MethodNode method) {
        return helpers.containsKey(new HandleKey(owner, method.name, method.desc));
    }

    String methodName(final String owner, final String name, final String desc) {
        final ClassNode declaration = classes.get(owner);
        if (declaration != null && declaration.methods.stream().anyMatch(m -> m.name.equals(name) &&
            m.desc.equals(desc) && (m.access & ACC_BRIDGE) != 0))
            throw unsupported("direct bridge method reference", owner + "." + name + desc);
        final String result = helpers.getOrDefault(new HandleKey(owner, name, desc), name);
        JavaSourceEmitter.identifier(result);
        return result;
    }

    boolean genericField(final String owner, final String name, final String descriptor) {
        final ClassNode declaration = classes.get(owner);
        return declaration != null && declaration.fields.stream().anyMatch(f -> f.name.equals(name) &&
            f.desc.equals(descriptor) && f.signature != null);
    }

    boolean knownEnum(final String owner) {
        final ClassNode declaration = classes.get(owner);
        return declaration != null && (declaration.access & ACC_ENUM) != 0;
    }

    boolean recordAccessor(final String owner, final String name, final String descriptor) {
        final ClassNode declaration = classes.get(owner);
        return declaration != null && (declaration.access & ACC_RECORD) != 0 && declaration.recordComponents != null &&
            declaration.recordComponents.stream().anyMatch(c -> c.name.equals(name) && ("()" + c.descriptor).equals(descriptor));
    }

    boolean genericRecordArgument(final String owner, final String descriptor, final int argument) {
        final ClassNode declaration = classes.get(owner);
        if (declaration == null || (declaration.access & ACC_RECORD) == 0 || declaration.recordComponents == null) return false;
        final Type[] parameters = Type.getArgumentTypes(descriptor);
        if (parameters.length != declaration.recordComponents.size()) return false;
        for (int i = 0; i < parameters.length; i++)
            if (!parameters[i].getDescriptor().equals(declaration.recordComponents.get(i).descriptor)) return false;
        return declaration.recordComponents.get(argument).signature != null;
    }

    boolean finalInstanceField(final String owner, final String name, final String descriptor) {
        final ClassNode declaration = classes.get(owner);
        return declaration != null && declaration.fields.stream().anyMatch(f -> f.name.equals(name) &&
            f.desc.equals(descriptor) && (f.access & (ACC_STATIC | ACC_FINAL)) == ACC_FINAL);
    }

    boolean blankStaticFinal(final String owner, final String name) {
        final ClassNode declaration = classes.get(owner);
        return declaration != null && declaration.fields.stream().anyMatch(f -> f.name.equals(name) &&
            (f.access & (ACC_STATIC | ACC_FINAL)) == (ACC_STATIC | ACC_FINAL) && f.value == null);
    }

    boolean privateMethod(final String owner, final String name, final String desc) {
        final ClassNode type = classes.get(owner);
        if (type == null) return false;
        for (final MethodNode method : type.methods)
            if (method.name.equals(name) && method.desc.equals(desc))
                return (method.access & org.objectweb.asm.Opcodes.ACC_PRIVATE) != 0;
        return false;
    }

    void add(final ClassNode type) {
        classes.put(type.name, type);
        for (final InnerClassNode inner : type.innerClasses) {
            final InnerClassNode previous = members.putIfAbsent(inner.name, inner);
            if (previous != null && (!java.util.Objects.equals(previous.outerName, inner.outerName) ||
                !java.util.Objects.equals(previous.innerName, inner.innerName) || previous.access != inner.access))
                throw unsupported("inconsistent inner class metadata", inner.name);
        }
    }

    void addEnclosingInstance(final ClassNode type, final InnerClassNode member) {
        enclosingInstances.put(type.name, new EnclosingInstance(type, member, this));
    }

    /** For the synthetic constructor by which other classes reach a private one
     * before nestmates, the descriptor of that private constructor. Its last,
     * extra argument only distinguishes the two and is always null. */
    String constructorAccessor(final String owner, final String descriptor) {
        final ClassNode declaration = classes.get(owner);
        if (declaration == null || enclosingInstances.containsKey(owner) || captures.containsKey(owner)) return null;
        final Type[] parameters = Type.getArgumentTypes(descriptor);
        if (parameters.length == 0 || parameters[parameters.length - 1].getSort() != Type.OBJECT) return null;
        final String target = Type.getMethodDescriptor(Type.VOID_TYPE,
            java.util.Arrays.copyOf(parameters, parameters.length - 1));
        MethodNode bridge = null;
        boolean privateTarget = false;
        for (final MethodNode method : declaration.methods) {
            if (!"<init>".equals(method.name)) continue;
            if (method.desc.equals(descriptor) && method.access == Opcodes.ACC_SYNTHETIC) bridge = method;
            if (method.desc.equals(target) && (method.access & Opcodes.ACC_PRIVATE) != 0) privateTarget = true;
        }
        if (bridge == null || !privateTarget || !bridge.tryCatchBlocks.isEmpty()) return null;
        final java.util.List<AbstractInsnNode> code = new BlockBuilder(bridge).code;
        if (code.size() != parameters.length + 2) return null;
        int slot = 0;
        for (int i = 0; i < parameters.length; i++) {
            final AbstractInsnNode load = code.get(i);
            final int opcode = i == 0 ? Opcodes.ALOAD : parameters[i - 1].getOpcode(Opcodes.ILOAD);
            if (!(load instanceof VarInsnNode) || load.getOpcode() != opcode || ((VarInsnNode) load).var != slot)
                return null;
            slot += i == 0 ? 1 : parameters[i - 1].getSize();
        }
        final AbstractInsnNode call = code.get(parameters.length);
        if (!(call instanceof MethodInsnNode) || call.getOpcode() != Opcodes.INVOKESPECIAL ||
            !owner.equals(((MethodInsnNode) call).owner) || !"<init>".equals(((MethodInsnNode) call).name) ||
            !target.equals(((MethodInsnNode) call).desc) ||
            code.get(parameters.length + 1).getOpcode() != Opcodes.RETURN) return null;
        return target;
    }

    EnclosingInstance enclosingInstance(final String name) { return enclosingInstances.get(name); }

    InnerClassNode member(final String name) { return members.get(name); }

    String javaType(final Type type) {
        switch (type.getSort()) {
            case Type.ARRAY:
                final StringBuilder array = new StringBuilder(javaType(type.getElementType()));
                for (int i = 0; i < type.getDimensions(); i++) array.append("[]");
                return array.toString();
            case Type.OBJECT:
                return objectName(type.getInternalName(), new HashSet<String>());
            default:
                return JavaSourceEmitter.javaType(type);
        }
    }

    private String objectName(final String name, final Set<String> seen) {
        if (!seen.add(name)) throw unsupported("cyclic inner class metadata", name);
        if (localTypes.containsKey(name)) {
            if (!localScope.contains(name)) throw unsupported("out-of-scope local type", name);
            return localTypes.get(name);
        }
        final InnerClassNode member = members.get(name);
        if (member == null) {
            final String qualified = JavaSourceEmitter.javaType(Type.getObjectType(name));
            if (name.indexOf('/') >= 0 && name.indexOf('$') < 0 && !classes.containsKey(name))
                externalNames.put(qualified, name);
            return qualified;
        }
        if (member.outerName == null || member.innerName == null)
            throw unsupported("local or anonymous type reference", name);
        JavaSourceEmitter.identifier(member.innerName);
        return objectName(member.outerName, seen) + "." + member.innerName;
    }

    String constructionType(final Type type) {
        final InnerClassNode member = members.get(type.getInternalName());
        if (member != null && (member.access & ACC_STATIC) == 0)
            throw unsupported("non-static member construction", member.name);
        return javaType(type);
    }

    private static UnsupportedOperationException unsupported(final String feature, final String name) {
        return new UnsupportedOperationException("Modern engine: unsupported " + feature + ": " + name);
    }
}
