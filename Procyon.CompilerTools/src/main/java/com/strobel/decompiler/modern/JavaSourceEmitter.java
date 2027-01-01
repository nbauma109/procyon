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
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InnerClassNode;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import static org.objectweb.asm.Opcodes.*;

/** Java lowering for the subset implemented by the new IL reader. */
final class JavaSourceEmitter {
    private static final Set<String> RESERVED = new HashSet<>(Arrays.asList(
        ("abstract assert boolean break byte case catch char class const continue default do double else enum " +
        "extends final finally float for goto if implements import instanceof int interface long native new package " +
        "private protected public return short static strictfp super switch synchronized this throw throws transient " +
        "try void volatile while true false null _ var yield record sealed permits").split(" ")));

    private final JavaTypeNames typeNames = new JavaTypeNames();
    private final Map<String, ClassNode> types = new LinkedHashMap<>();
    private final Map<String, java.util.List<ClassNode>> localRecords = new LinkedHashMap<>();
    private final Map<String, JavacEnumSwitchMap> javacSwitchMaps = new LinkedHashMap<>();
    private final Set<String> enumSentinels = new HashSet<>(), usedEnumSentinels = new HashSet<>();

    private static String methodKey(final String owner, final MethodNode method) {
        return owner + "." + method.name + method.desc;
    }

    String emit(final MetadataFile metadata, final ModernDecompiler.ClassBytes resolver) throws IOException {
        final ClassNode root = metadata.type;
        typeNames.resolver(resolver);
        collect(root, resolver);
        typeNames.prepareLambdaHelpers();
        validateSealedHierarchy();
        if (!empty(root.nestMembers) && !types.keySet().containsAll(root.nestMembers))
            throw unsupported("unreconstructed nest members", root.name);
        final StringBuilder out = new StringBuilder();
        final String[] names = root.name.split("/", -1);
        for (final String name : names) identifier(name);
        if (names.length > 1)
            out.append("package ").append(root.name.substring(0, root.name.lastIndexOf('/')).replace('/', '.')).append(";\n\n");
        emitType(root, out, "");
        if (!usedEnumSentinels.containsAll(enumSentinels))
            throw unsupported("unverified synthetic constructor sentinel", root.name);
        return out.toString();
    }

    private void collect(final ClassNode type, final ModernDecompiler.ClassBytes resolver) throws IOException {
        if (types.putIfAbsent(type.name, type) != null)
            throw unsupported("duplicate or cyclic member type", type.name);
        typeNames.add(type);
        final java.util.List<InnerClassNode> ordered = new java.util.ArrayList<>(type.innerClasses);
        ordered.sort(java.util.Comparator.comparing(i -> !type.name.equals(i.outerName)));
        for (final InnerClassNode inner : ordered) {
            if (type.name.equals(inner.outerName)) {
                if (inner.innerName == null || (inner.access & ACC_STATIC) == 0)
                    throw unsupported("non-static or anonymous member type", inner.name);
                if (!inner.name.equals(type.name + "$" + inner.innerName))
                    throw unsupported("member binary name", inner.name);
                identifier(inner.innerName);
                final byte[] bytes = resolver.load(inner.name);
                if (bytes == null) throw unsupported("missing member class", inner.name);
                final ClassNode child = new MetadataFile(bytes).type;
                if (!inner.name.equals(child.name))
                    throw unsupported("member class name mismatch", child.name);
                boolean declared = false;
                for (final InnerClassNode entry : child.innerClasses)
                    if (entry.name.equals(inner.name) && type.name.equals(entry.outerName) &&
                        inner.innerName.equals(entry.innerName) && entry.access == inner.access) declared = true;
                if (!declared) throw unsupported("missing member declaration metadata", child.name);
                collect(child, resolver);
            }
            else if (inner.outerName == null && inner.name.startsWith(type.name + "$")) {
                if (types.containsKey(inner.name)) continue;
                if (inner.innerName == null) {
                    final byte[] bytes = resolver.load(inner.name);
                    if (bytes == null) throw unsupported("missing anonymous type", inner.name);
                    final ClassNode child = new MetadataFile(bytes).type;
                    if (!inner.name.equals(child.name)) throw unsupported("anonymous type name", inner.name);
                    if ((type.access & ACC_ENUM) != 0 && type.name.equals(child.superName) &&
                        type.name.equals(child.outerClass) && child.outerMethod == null &&
                        (child.access & ACC_ENUM) != 0) {
                        types.put(child.name, child);
                        typeNames.add(child);
                        continue;
                    }
                    if (child.access == (ACC_SYNTHETIC | ACC_SUPER) && !child.fields.isEmpty()) {
                        final JavacEnumSwitchMap table = new JavacEnumSwitchMap(child, type, inner);
                        if (javacSwitchMaps.values().stream().anyMatch(t ->
                            t.enclosing.equals(table.enclosing) && t.simpleName.equals(table.simpleName)))
                            throw unsupported("multiple javac switch map holders", type.name);
                        javacSwitchMaps.put(child.name, table);
                        types.put(child.name, child);
                        typeNames.add(child);
                        typeNames.addSwitchMap(table);
                        continue;
                    }
                    // javac's empty access-constructor sentinel on pre-nestmate targets.
                    if (child.access == (ACC_SYNTHETIC | ACC_SUPER) && child.fields.isEmpty() &&
                        child.methods.isEmpty() && child.interfaces.isEmpty() && type.name.equals(child.outerClass) &&
                        child.outerMethod == null && "java/lang/Object".equals(child.superName) &&
                        empty(child.visibleAnnotations) && empty(child.invisibleAnnotations) &&
                        empty(child.visibleTypeAnnotations) && empty(child.invisibleTypeAnnotations) && empty(child.attrs)) {
                        enumSentinels.add(child.name);
                        types.put(child.name, child);
                        typeNames.add(child);
                        continue;
                    }
                }
                // A local record is implicitly static and cannot capture a live
                // enclosing instance or local. Only restore the unambiguous
                // binary naming shape and a verified EnclosingMethod owner.
                if (inner.innerName == null || !inner.name.equals(type.name + "$1" + inner.innerName) ||
                    (inner.access & (ACC_STATIC | ACC_FINAL)) != (ACC_STATIC | ACC_FINAL))
                    throw unsupported("local or anonymous type", inner.name);
                identifier(inner.innerName);
                final byte[] bytes = resolver.load(inner.name);
                if (bytes == null) throw unsupported("missing local record", inner.name);
                final ClassNode child = new MetadataFile(bytes).type;
                if (!inner.name.equals(child.name) || (child.access & ACC_RECORD) == 0 ||
                    !type.name.equals(child.outerClass) || child.outerMethod == null || child.outerMethodDesc == null ||
                    child.innerClasses.stream().noneMatch(entry -> entry.name.equals(inner.name) &&
                        entry.outerName == null && inner.innerName.equals(entry.innerName) && entry.access == inner.access))
                    throw unsupported("local record metadata", inner.name);
                final MethodNode method = type.methods.stream().filter(m -> m.name.equals(child.outerMethod) &&
                    m.desc.equals(child.outerMethodDesc)).findFirst().orElseThrow(() -> unsupported("local record owner", inner.name));
                if (method.name.startsWith("<")) throw unsupported("local record in initializer", inner.name);
                final java.util.List<ClassNode> siblings = localRecords.computeIfAbsent(methodKey(type.name, method),
                    key -> new java.util.ArrayList<>());
                // Restrict to one local record per method for now: no lexical
                // ordering or interdependent local type declarations to recover.
                if (!siblings.isEmpty()) throw unsupported("multiple local records", inner.name);
                siblings.add(child);
                typeNames.addLocalRecord(child.name, inner.innerName);
                collect(child, resolver);
            }
        }
    }

    private void emitType(final ClassNode type, final StringBuilder output, final String indent) {
        final InnerClassNode member = typeNames.member(type.name);
        final boolean isLocal = typeNames.isLocalRecord(type.name);
        final Set<String> previousScope = typeNames.localScope(isLocal ?
            java.util.Collections.singleton(type.name) : java.util.Collections.emptySet());
        final boolean isEnum = (type.access & ACC_ENUM) != 0;
        final boolean isRecord = (type.access & ACC_RECORD) != 0;
        final boolean isInterface = (type.access & ACC_INTERFACE) != 0;
        final int access = member == null ? type.access : member.access;
        if (type.superName == null || (!isRecord && !isEnum && type.signature != null) || (!isLocal && type.outerClass != null) ||
            (type.nestHostClass != null && member == null) ||
            (!isRecord && !empty(type.recordComponents)) ||
            !empty(type.visibleAnnotations) || !empty(type.invisibleAnnotations) ||
            !empty(type.visibleTypeAnnotations) || !empty(type.invisibleTypeAnnotations) || !empty(type.attrs) ||
            (type.access & ~(ACC_PUBLIC | ACC_FINAL | ACC_SUPER | ACC_ABSTRACT | ACC_INTERFACE | ACC_RECORD | ACC_ENUM)) != 0 ||
            (access & ~(ACC_PUBLIC | ACC_PROTECTED | ACC_PRIVATE | ACC_STATIC | ACC_FINAL |
                        ACC_SUPER | ACC_ABSTRACT | ACC_INTERFACE | ACC_RECORD | ACC_ENUM)) != 0 ||
            (member != null && ((!isLocal && member.outerName == null) || member.innerName == null || (access & ACC_STATIC) == 0)) ||
            (isInterface && !"java/lang/Object".equals(type.superName)))
            throw unsupported("class structure", type.name);

        final EnumLowering enumType = isEnum ? new EnumLowering(type, types, typeNames, javacSwitchMaps.keySet()) : null;
        if (isEnum) {
            enumType.verifyReferences(types.values(), type);
            usedEnumSentinels.addAll(enumType.constructorSentinels);
        }
        final RecordLowering record = isRecord ? new RecordLowering(type, access, typeNames) : null;
        final String simpleName = member == null ? type.name.substring(type.name.lastIndexOf('/') + 1) : member.innerName;
        identifier(simpleName);
        final StringBuilder out = new StringBuilder();
        modifiers(out, access & ~(ACC_SUPER | (isInterface ? ACC_ABSTRACT : 0) |
            (isRecord || isEnum ? ACC_RECORD | ACC_ENUM | ACC_FINAL | ACC_STATIC | ACC_ABSTRACT : 0)));
        if (!isEnum && !empty(type.permittedSubclasses)) out.append("sealed ");
        else if (!isRecord && !isEnum && (type.access & ACC_FINAL) == 0 && hasSealedParent(type))
            out.append("non-sealed ");
        out.append(isRecord ? "record " : isEnum ? "enum " : isInterface ? "interface " : "class ").append(simpleName);
        if (isRecord) {
            out.append(record.signature.formals).append('(');
            for (int i = 0; i < record.components.size(); i++) {
                if (i != 0) out.append(", ");
                final org.objectweb.asm.tree.RecordComponentNode component = record.components.get(i);
                String componentType = record.componentTypes.get(i);
                if (record.varargs && i == record.components.size() - 1)
                    componentType = componentType.substring(0, componentType.length() - 2) + "...";
                out.append(componentType).append(' ').append(component.name);
            }
            out.append(')');
        }
        if (!isRecord && !isEnum && !isInterface && !"java/lang/Object".equals(type.superName))
            out.append(" extends ").append(typeNames.javaType(Type.getObjectType(type.superName)));
        if (!type.interfaces.isEmpty()) {
            out.append(isInterface ? " extends " : " implements ");
            for (int i = 0; i < type.interfaces.size(); i++) {
                if (i != 0) out.append(", ");
                out.append(isRecord ? record.signature.interfaces.get(i) : typeNames.javaType(Type.getObjectType(type.interfaces.get(i))));
            }
        }
        if (!isEnum && !empty(type.permittedSubclasses)) {
            out.append(" permits ");
            for (int i = 0; i < type.permittedSubclasses.size(); i++) {
                if (i != 0) out.append(", ");
                out.append(typeNames.javaType(Type.getObjectType(type.permittedSubclasses.get(i))));
            }
        }
        out.append(" {\n");
        if (isEnum) {
            if (enumType.constants.isEmpty()) out.append("    ;\n");
            for (int i = 0; i < enumType.constants.size(); i++) {
                final String constant = enumType.constants.get(i);
                out.append("    ").append(constant);
                final java.util.List<String> arguments = enumType.constantArguments.get(constant);
                if (!arguments.isEmpty()) out.append('(').append(String.join(", ", arguments)).append(')');
                final ClassNode body = enumType.constantBodies.get(constant);
                if (body != null) {
                    out.append(" {\n");
                    enumType.emitBody(body, out, typeNames);
                    out.append("    }");
                }
                out.append(i + 1 == enumType.constants.size() ? ";\n" : ",\n");
            }
        }
        final Set<MethodNode> switchTableMethods = new HashSet<>();
        final Set<String> instanceFinals = new HashSet<>();
        final Map<String, String> constructorDelegations = new LinkedHashMap<>();
        for (final FieldNode field : type.fields) {
            if (field.name.startsWith("$SWITCH_TABLE$") && (field.access & ACC_SYNTHETIC) != 0) {
                final EnumSwitchTable table = new EnumSwitchTable(type, field);
                table.emit(out, typeNames);
                switchTableMethods.add(table.method);
                continue;
            }
            if ((isRecord && record.implicit(field)) || (isEnum && enumType.implicit(field))) continue;
            if (field.signature != null || !empty(field.visibleAnnotations) ||
                !empty(field.invisibleAnnotations) || !empty(field.visibleTypeAnnotations) ||
                !empty(field.invisibleTypeAnnotations) || !empty(field.attrs) ||
                (field.access & ~(ACC_PUBLIC | ACC_PRIVATE | ACC_PROTECTED | ACC_STATIC | ACC_FINAL | ACC_VOLATILE | ACC_TRANSIENT)) != 0 ||
                ((field.access & (ACC_FINAL | ACC_STATIC)) == ACC_FINAL &&
                    isEnum && !enumType.assignedInstanceField(field)) ||
                ((field.access & (ACC_STATIC | ACC_FINAL)) == (ACC_STATIC | ACC_FINAL) && field.value == null &&
                    !hasStaticInitializerAssignment(type, field)))
                throw unsupported("field declaration", field.name);
            if ((field.access & (ACC_FINAL | ACC_STATIC)) == ACC_FINAL && !isEnum)
                instanceFinals.add(field.name);
            identifier(field.name);
            out.append("    ");
            modifiers(out, field.access);
            if ((field.access & ACC_VOLATILE) != 0) out.append("volatile ");
            if ((field.access & ACC_TRANSIENT) != 0) out.append("transient ");
            final Type fieldType = Type.getType(field.desc);
            out.append(typeNames.javaType(fieldType)).append(' ').append(field.name);
            if (field.value != null) {
                if ((field.access & (ACC_STATIC | ACC_FINAL)) != (ACC_STATIC | ACC_FINAL))
                    throw unsupported("constant field flags", field.name);
                final ILFunction.Expression literal = ILReader.literal(field.value);
                out.append(" = ");
                if (Type.BOOLEAN_TYPE.equals(fieldType)) out.append(((Integer) field.value & 1) != 0);
                else if (StackType.of(fieldType) == StackType.I4 && !Type.INT_TYPE.equals(fieldType))
                    out.append('(').append(typeNames.javaType(fieldType)).append(") ").append(literal.render());
                else if (fieldType.equals(literal.type())) out.append(literal.render());
                else throw unsupported("constant field type", field.name);
            }
            out.append(";\n");
        }
        if (isEnum) enumType.emitConstructor(out, simpleName, typeNames);
        boolean constructor = isRecord || isEnum;
        for (final MethodNode method : type.methods) {
            typeNames.localScope(isLocal ? java.util.Collections.singleton(type.name) : java.util.Collections.emptySet());
            if (switchTableMethods.contains(method) || (isRecord && record.implicit(method)) || (isEnum && enumType.implicit(method)) || typeNames.deserializationAdapter(method)) continue;
            final boolean lambdaHelper = typeNames.lambdaHelper(type.name, method);
            final boolean fieldAccessor = syntheticFieldGetter(type, method);
            if (!empty(method.visibleAnnotations) ||
                !empty(method.invisibleAnnotations) || !empty(method.visibleTypeAnnotations) ||
                !empty(method.invisibleTypeAnnotations) || method.visibleParameterAnnotations != null ||
                method.invisibleParameterAnnotations != null || !empty(method.attrs) ||
                (method.access & ~(ACC_PUBLIC | ACC_PROTECTED | ACC_PRIVATE | ACC_STATIC | ACC_FINAL |
                                   ACC_SYNCHRONIZED | ACC_STRICT | ACC_ABSTRACT | ACC_VARARGS | (lambdaHelper || fieldAccessor ? ACC_SYNTHETIC : 0))) != 0)
                throw unsupported("method declaration", method.name);
            if (isInterface && lambdaHelper && (method.access & ACC_PRIVATE) != 0 && type.version < V9)
                throw unsupported("Java 8 private interface lambda helper", method.name);
            final MethodSignature signature = method.signature == null ? null :
                MethodSignature.parse(method, typeNames, isRecord ? record.signature.variables : java.util.Collections.emptyMap());
            final boolean abstractMethod = (method.access & ACC_ABSTRACT) != 0;
            final java.util.List<String> parameterNames = isRecord && method == record.canonical ?
                record.components.stream().map(c -> c.name).collect(java.util.stream.Collectors.toList()) :
                java.util.Collections.emptyList();
            final java.util.List<ClassNode> methodLocals = localRecords.getOrDefault(methodKey(type.name, method),
                java.util.Collections.emptyList());
            final Set<String> scope = new HashSet<>();
            if (isLocal) scope.add(type.name);
            for (final ClassNode local : methodLocals) scope.add(local.name);
            typeNames.localScope(scope);
            final ILFunction function = abstractMethod ? null :
                new ILReader(type.name, type.superName, method, typeNames, parameterNames).read();
            if (isRecord && function != null && function.constructor && method != record.canonical &&
                (function.constructorInvocation == null || !function.constructorInvocation.startsWith("this(")))
                throw unsupported("noncanonical record constructor", type.name);
            if ("<clinit>".equals(method.name)) {
                if (isInterface) throw unsupported("interface static initializer", type.name);
                // A source static initializer cannot contain a return statement.
                // Only accept the common single terminal return, not early exits
                // buried in branches. Preserve bytecode ordering within the block.
                if (function.body.isEmpty() ||
                    !(function.body.get(function.body.size() - 1) instanceof ILFunction.Return) ||
                    function.blocks.stream().filter(b -> b.statements.stream()
                        .anyMatch(st -> st instanceof ILFunction.Return)).count() != 1)
                    throw unsupported("static initializer exits", method.name);
                out.append("    static {\n");
                ILFunction.emitAll(function.locals, out, "        ");
                ILFunction.emitAll(function.body.subList(0, function.body.size() - 1), out, "        ");
                out.append("    }\n");
                continue;
            }
            if (function != null && function.constructor) {
                constructor = true;
                if (!instanceFinals.isEmpty()) {
                    FinalFieldInitialization.validate(function, instanceFinals);
                    constructorDelegations.put(method.desc, function.delegatedConstructorDescriptor);
                }
                // The compiler supplies exactly this constructor if it is the sole
                // constructor, has the class visibility and no declared throws.
                if (!isRecord && function.constructorInvocation == null && Type.getArgumentTypes(method.desc).length == 0 &&
                    empty(method.exceptions) && method.access == (access & (ACC_PUBLIC | ACC_PROTECTED | ACC_PRIVATE)) &&
                    type.methods.stream().filter(m -> "<init>".equals(m.name)).count() == 1 &&
                    function.locals.isEmpty() && function.body.size() == 1 &&
                    function.body.get(0) instanceof ILFunction.Return)
                    continue;
            }
            out.append("    ");
            modifiers(out, method.access & ~(isInterface ? ACC_ABSTRACT : 0));
            if (isInterface && !abstractMethod && (method.access & (ACC_STATIC | ACC_PRIVATE)) == 0) out.append("default ");
            if (function != null && function.constructor) {
                constructor = true;
                out.append(simpleName);
            }
            else {
                out.append(signature == null ? typeNames.javaType(Type.getReturnType(method.desc)) : signature.returnType)
                    .append(' ').append(typeNames.methodName(type.name, method.name, method.desc));
            }
            out.append('(');
            final Type[] parameters = Type.getArgumentTypes(method.desc);
            for (int i = 0; i < parameters.length; i++) {
                if (i != 0) out.append(", ");
                String parameterType = signature == null ? typeNames.javaType(parameters[i]) : signature.parameters.get(i);
                if ((method.access & ACC_VARARGS) != 0 && i == parameters.length - 1) {
                    if (!parameterType.endsWith("[]")) throw unsupported("varargs parameter", method.name);
                    parameterType = parameterType.substring(0, parameterType.length() - 2) + "...";
                }
                out.append(parameterType).append(' ').append(parameterNames.isEmpty() ? "p" + i : parameterNames.get(i));
            }
            out.append(')');
            if (!empty(method.exceptions)) {
                out.append(" throws ");
                for (int i = 0; i < method.exceptions.size(); i++) {
                    if (i != 0) out.append(", ");
                    out.append(typeNames.javaType(Type.getObjectType(method.exceptions.get(i))));
                }
            }
            if (abstractMethod) {
                if (method.instructions.size() != 0) throw unsupported("abstract method body", method.name);
                out.append(";\n");
                continue;
            }
            out.append(" {\n");
            if (function.constructorInvocation != null)
                out.append("        ").append(function.constructorInvocation).append('\n');
            if (typeNames.interfaceReceiverHelper(method)) out.append("        java.util.Objects.requireNonNull(p0);\n");
            for (final ClassNode local : methodLocals) emitType(local, out, "        ");
            ILFunction.emitAll(function.locals, out, "        ");
            final int size = function.body.size();
            final boolean implicitReturn = function.constructor && size > 0 &&
                function.body.get(size - 1) instanceof ILFunction.Return;
            ILFunction.emitAll(function.body.subList(0, implicitReturn ? size - 1 : size), out, "        ");
            out.append("    }\n");
        }
        if (!instanceFinals.isEmpty()) FinalFieldInitialization.validateDelegation(constructorDelegations);
        if (!constructor && !isInterface) throw unsupported("missing constructor", type.name);
        // javac writes record member declarations in reverse order. Retain
        // that order for record owners; ordinary classes retain the stable
        // name order used by the initial emitter.
        final java.util.List<InnerClassNode> children = type.innerClasses.stream()
            .filter(inner -> type.name.equals(inner.outerName)).collect(java.util.stream.Collectors.toList());
        if (isRecord) java.util.Collections.reverse(children);
        else children.sort(java.util.Comparator.comparing(inner -> inner.innerName));
        for (final InnerClassNode inner : children) emitType(types.get(inner.name), out, "    ");
        for (final JavacEnumSwitchMap map : javacSwitchMaps.values())
            if (type.name.equals(map.enclosing)) map.emit(out, typeNames);
        out.append("}\n");
        if (isRecord && member != null && out.toString().endsWith(" {\n}\n"))
            output.append(indent).append(out.substring(0, out.length() - 3)).append("}\n");
        else for (final String line : out.toString().split("\n"))
            output.append(indent).append(line).append('\n');
        typeNames.localScope(previousScope);
    }

    /** Rebuild sealed declarations only when the complete direct hierarchy is
     * known within the source unit. Infer non-sealed from direct parent links,
     * not from an absence of ACC_FINAL alone. */
    private void validateSealedHierarchy() {
        for (final ClassNode type : types.values()) {
            if (empty(type.permittedSubclasses)) continue;
            if ((type.access & (ACC_FINAL | ACC_RECORD)) != 0 ||
                new HashSet<>(type.permittedSubclasses).size() != type.permittedSubclasses.size())
                throw unsupported("sealed declaration", type.name);
            for (final String permitted : type.permittedSubclasses) {
                final ClassNode child = types.get(permitted);
                if (child == null || !(type.name.equals(child.superName) || child.interfaces.contains(type.name)))
                    throw unsupported("missing or inconsistent permitted subtype", permitted);
            }
            for (final ClassNode child : types.values())
                if ((type.name.equals(child.superName) || child.interfaces.contains(type.name)) &&
                    !type.permittedSubclasses.contains(child.name))
                    throw unsupported("unpermitted direct subtype", child.name);
        }
    }

    private boolean hasSealedParent(final ClassNode type) {
        for (final ClassNode parent : types.values())
            if (!empty(parent.permittedSubclasses) && parent.permittedSubclasses.contains(type.name)) return true;
        return false;
    }

    private static boolean hasStaticInitializerAssignment(final ClassNode type, final FieldNode field) {
        int writes = 0;
        for (final MethodNode method : type.methods) {
            for (final org.objectweb.asm.tree.AbstractInsnNode instruction : method.instructions) {
                if (instruction.getOpcode() != PUTSTATIC) continue;
                final org.objectweb.asm.tree.FieldInsnNode put = (org.objectweb.asm.tree.FieldInsnNode) instruction;
                if (!put.owner.equals(type.name) || !put.name.equals(field.name) || !put.desc.equals(field.desc)) continue;
                if (!"<clinit>".equals(method.name)) return false;
                writes++;
            }
        }
        return writes == 1;
    }

    /** Preserve pre-nestmate javac/ECJ private-field accessors as ordinary
     * source methods. Do not silently drop synthetic methods or bridges. */
    private static boolean syntheticFieldGetter(final ClassNode owner, final MethodNode method) {
        if (method.access != (ACC_STATIC | ACC_SYNTHETIC) || !method.name.matches("access\\$[0-9]+") ||
            !method.tryCatchBlocks.isEmpty()) return false;
        final BlockBuilder graph = new BlockBuilder(method);
        if (graph.code.size() != 3 || !(graph.code.get(0) instanceof org.objectweb.asm.tree.VarInsnNode) ||
            graph.code.get(0).getOpcode() != ALOAD ||
            ((org.objectweb.asm.tree.VarInsnNode) graph.code.get(0)).var != 0 ||
            !(graph.code.get(1) instanceof org.objectweb.asm.tree.FieldInsnNode) ||
            graph.code.get(1).getOpcode() != GETFIELD) return false;
        final org.objectweb.asm.tree.FieldInsnNode field = (org.objectweb.asm.tree.FieldInsnNode) graph.code.get(1);
        final Type fieldType = Type.getType(field.desc);
        if (!owner.name.equals(field.owner) ||
            !method.desc.equals(Type.getMethodDescriptor(fieldType, Type.getObjectType(owner.name))) ||
            graph.code.get(2).getOpcode() != fieldType.getOpcode(IRETURN)) return false;
        for (final FieldNode declaration : owner.fields)
            if (declaration.name.equals(field.name) && declaration.desc.equals(field.desc) &&
                (declaration.access & (ACC_PRIVATE | ACC_STATIC)) == ACC_PRIVATE) return true;
        return false;
    }

    private static boolean empty(final java.util.Collection<?> values) {
        return values == null || values.isEmpty();
    }

    static void identifier(final String name) {
        if (name.isEmpty() || RESERVED.contains(name) || !Character.isJavaIdentifierStart(name.charAt(0)))
            throw unsupported("Java identifier", name);
        for (int i = 1; i < name.length(); i++)
            if (!Character.isJavaIdentifierPart(name.charAt(i)) || Character.isIdentifierIgnorable(name.charAt(i)))
                throw unsupported("Java identifier", name);
    }

    static String javaType(final Type type) {
        switch (type.getSort()) {
            case Type.VOID: case Type.BOOLEAN: case Type.BYTE: case Type.CHAR: case Type.SHORT: case Type.INT: case Type.LONG: case Type.FLOAT: case Type.DOUBLE:
                return type.getClassName();
            case Type.ARRAY:
                final StringBuilder array = new StringBuilder(javaType(type.getElementType()));
                for (int i = 0; i < type.getDimensions(); i++) array.append("[]");
                return array.toString();
            case Type.OBJECT:
                for (final String name : type.getInternalName().split("/", -1)) identifier(name);
                return type.getClassName();
            default: throw unsupported("Java type", type.toString());
        }
    }

    private static void modifiers(final StringBuilder out, final int access) {
        if ((access & ACC_PUBLIC) != 0) out.append("public ");
        if ((access & ACC_PROTECTED) != 0) out.append("protected ");
        if ((access & ACC_PRIVATE) != 0) out.append("private ");
        if ((access & ACC_STATIC) != 0) out.append("static ");
        if ((access & ACC_FINAL) != 0) out.append("final ");
        if ((access & ACC_ABSTRACT) != 0) out.append("abstract ");
        if ((access & ACC_SYNCHRONIZED) != 0) out.append("synchronized ");
        if ((access & ACC_STRICT) != 0) out.append("strictfp ");
    }

    private static UnsupportedOperationException unsupported(final String feature, final String name) {
        return new UnsupportedOperationException("Modern engine: unsupported " + feature + ": " + name);
    }
}
