/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 * Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
 */

package com.strobel.decompiler.modern;

import javax.lang.model.SourceVersion;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;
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
    private final Map<MethodNode, java.util.List<LocalNames.Range>> localTables = new java.util.IdentityHashMap<>();
    private final Map<MethodNode, Integer> sourceLines = new java.util.IdentityHashMap<>();
    private final Map<String, java.util.List<ClassNode>> localTypes = new LinkedHashMap<>();
    private final Map<String, JavacEnumSwitchMap> javacSwitchMaps = new LinkedHashMap<>();
    private final Map<String, java.util.List<ClassNode>> anonymousTypes = new LinkedHashMap<>();
    private final Map<FieldNode, EnumSwitchTable> enumSwitchTables = new LinkedHashMap<>();
    private final Map<MethodNode, java.util.List<ScopedSwitchTable>> scopedSwitchTables = new LinkedHashMap<>();
    private final Map<MethodNode, java.util.List<JavacEnumSwitchMap>> scopedJavacMaps = new LinkedHashMap<>();
    private final Set<MethodNode> relocatedSwitchMethods = new HashSet<>();
    private final Set<String> enumSentinels = new HashSet<>(), usedEnumSentinels = new HashSet<>();

    private static String methodKey(final String owner, final MethodNode method) {
        return owner + "." + method.name + method.desc;
    }

    String emit(final MetadataFile metadata, final ModernDecompiler.ClassBytes resolver) throws IOException {
        localTables.putAll(metadata.locals);
        sourceLines.putAll(metadata.lines);
        final ClassNode root = metadata.type;
        typeNames.resolver(resolver);
        collect(root, resolver);
        typeNames.verifyCaptureNames();
        prepareScopedSwitchTables();
        typeNames.prepareLambdaHelpers();
        validateSealedHierarchy();
        prepareHoistedAccessors(root);
        if (!empty(root.nestMembers) && !types.keySet().containsAll(root.nestMembers))
            throw unsupported("unreconstructed nest members", root.name);
        final StringBuilder out = new StringBuilder();
        final String[] names = root.name.split("/", -1);
        for (final String name : names) identifier(name);
        if (names.length > 1)
            out.append("package ").append(root.name.substring(0, root.name.lastIndexOf('/')).replace('/', '.')).append(";\n\n");
        emitType(root, out, "");
        out.insert(out.lastIndexOf("}"), hoisted);
        if (!usedEnumSentinels.containsAll(enumSentinels))
            throw unsupported("unverified synthetic constructor sentinel", root.name);
        return typeNames.shortenNames(anonymousTypes.isEmpty() ? out.toString() : indented(out), root.name);
    }

    /** Anonymous class bodies are spliced into expressions, so indent again. */
    private static String indented(final CharSequence source) {
        final StringBuilder out = new StringBuilder();
        int depth = 0;
        for (final String line : source.toString().split("\n", -1)) {
            final String text = line.trim();
            if (text.startsWith("}")) depth--;
            for (int i = 0; i < depth && !text.isEmpty(); i++) out.append("    ");
            out.append(text).append('\n');
            char quote = 0;
            for (int i = text.startsWith("}") ? 1 : 0; i < text.length(); i++) {
                final char c = text.charAt(i);
                if (quote != 0) {
                    if (c == '\\') i++;
                    else if (c == quote) quote = 0;
                }
                else if (c == '"' || c == '\'') quote = c;
                else if (text.startsWith("//", i)) break;
                else if (c == '{') depth++;
                else if (c == '}') depth--;
            }
        }
        out.setLength(out.length() - 1);
        return out.toString();
    }

    private final StringBuilder hoisted = new StringBuilder();

    /** Before Java 16 an inner class cannot declare the static bridge to its
     * private members, but the top level class has the same access to them. */
    private void prepareHoistedAccessors(final ClassNode root) {
        final Set<String> declared = new HashSet<>();
        for (final MethodNode method : root.methods)
            declared.add(method.name + method.desc.substring(0, method.desc.indexOf(')') + 1));
        for (final ClassNode type : types.values()) {
            if (type == root || type.version >= V16 || typeNames.enclosingInstance(type.name) == null) continue;
            for (final MethodNode method : type.methods) {
                if (!syntheticAccessor(type, method) || inlinedHelper(type, method)) continue;
                if (!declared.add(method.name + method.desc.substring(0, method.desc.indexOf(')') + 1)))
                    throw unsupported("ambiguous inner class accessor", method.name);
                typeNames.hoistAccessor(type.name, method.name, method.desc, root.name);
            }
        }
    }

    private void collect(final ClassNode type, final ModernDecompiler.ClassBytes resolver) throws IOException {
        if (types.putIfAbsent(type.name, type) != null)
            throw unsupported("duplicate or cyclic member type", type.name);
        typeNames.add(type);
        final java.util.List<InnerClassNode> ordered = new java.util.ArrayList<>(type.innerClasses);
        ordered.sort(java.util.Comparator.comparing(i -> !type.name.equals(i.outerName)));
        for (final InnerClassNode inner : ordered) {
            if (type.name.equals(inner.outerName)) {
                if (inner.innerName == null) {
                    // Some compilers record the sentinel as a member of its class.
                    final byte[] bytes = resolver.load(inner.name);
                    final ClassNode child = bytes == null ? null : read(bytes);
                    if (child == null || !inner.name.equals(child.name) || !accessSentinel(child, type))
                        throw unsupported("anonymous member type", inner.name);
                    enumSentinels.add(child.name);
                    types.put(child.name, child);
                    typeNames.add(child);
                    continue;
                }
                if (!inner.name.equals(type.name + "$" + inner.innerName))
                    throw unsupported("member binary name", inner.name);
                identifier(inner.innerName);
                final byte[] bytes = resolver.load(inner.name);
                if (bytes == null) throw unsupported("missing member class", inner.name);
                final ClassNode child = read(bytes);
                if (!inner.name.equals(child.name))
                    throw unsupported("member class name mismatch", child.name);
                boolean declared = false;
                for (final InnerClassNode entry : child.innerClasses)
                    if (entry.name.equals(inner.name) && type.name.equals(entry.outerName) &&
                        inner.innerName.equals(entry.innerName) && entry.access == inner.access) declared = true;
                if (!declared) throw unsupported("missing member declaration metadata", child.name);
                if ((inner.access & ACC_STATIC) == 0) typeNames.addEnclosingInstance(child, inner);
                collect(child, resolver);
            }
            else if (inner.outerName == null && inner.name.startsWith(type.name + "$")) {
                if (types.containsKey(inner.name)) continue;
                if (inner.innerName == null) {
                    final byte[] bytes = resolver.load(inner.name);
                    if (bytes == null) throw unsupported("missing anonymous type", inner.name);
                    final ClassNode child = read(bytes);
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
                    if (accessSentinel(child, type)) {
                        enumSentinels.add(child.name);
                        types.put(child.name, child);
                        typeNames.add(child);
                        continue;
                    }
                }
                if (inner.innerName == null || (inner.access & ACC_STATIC) == 0) {
                    collectCaptured(type, inner, resolver);
                    continue;
                }
                // Local records, enums and interfaces are implicitly static.
                // Restore only the unambiguous binary naming shape and a
                // verified EnclosingMethod owner.
                if (inner.innerName == null || !inner.name.equals(type.name + "$1" + inner.innerName) ||
                    (inner.access & ACC_STATIC) == 0 ||
                    (inner.access & (ACC_PUBLIC | ACC_PRIVATE | ACC_PROTECTED)) != 0)
                    throw unsupported("local or anonymous type", inner.name);
                identifier(inner.innerName);
                final byte[] bytes = resolver.load(inner.name);
                if (bytes == null) throw unsupported("missing local type", inner.name);
                final ClassNode child = read(bytes);
                if (!inner.name.equals(child.name) || (child.access & (ACC_RECORD | ACC_ENUM | ACC_INTERFACE)) == 0 ||
                    !type.name.equals(child.outerClass) || child.outerMethod == null || child.outerMethodDesc == null ||
                    child.innerClasses.stream().noneMatch(entry -> entry.name.equals(inner.name) &&
                        entry.outerName == null && inner.innerName.equals(entry.innerName) && entry.access == inner.access))
                    throw unsupported("local type metadata", inner.name);
                final MethodNode method = type.methods.stream().filter(m -> m.name.equals(child.outerMethod) &&
                    m.desc.equals(child.outerMethodDesc)).findFirst().orElseThrow(() -> unsupported("local type owner", inner.name));
                if (method.name.startsWith("<")) throw unsupported("local type in initializer", inner.name);
                final java.util.List<ClassNode> siblings = localTypes.computeIfAbsent(methodKey(type.name, method),
                    key -> new java.util.ArrayList<>());
                // Distinct names can be hoisted to the method prologue.
                // Each declaration is still emitted with only its own type
                // in scope, so interdependent siblings fail closed.
                if (siblings.stream().anyMatch(t -> inner.innerName.equals(typeNames.member(t.name).innerName)))
                    throw unsupported("duplicate local type name", inner.name);
                siblings.add(child);
                typeNames.addLocalType(child.name, inner.innerName);
                collect(child, resolver);
            }
        }
        verifyAnonymousNumbering(type);
    }

    private boolean accessSentinel(final ClassNode child, final ClassNode type) {
        return child.access == (ACC_SYNTHETIC | ACC_SUPER) && child.fields.isEmpty() && child.methods.isEmpty() &&
            child.interfaces.isEmpty() && type.name.equals(child.outerClass) && child.outerMethod == null &&
            "java/lang/Object".equals(child.superName) && empty(child.visibleAnnotations) &&
            empty(child.invisibleAnnotations) && empty(child.visibleTypeAnnotations) &&
            empty(child.invisibleTypeAnnotations) && empty(child.attrs);
    }

    /** Retain binary names rather than renumbering: javac numbers anonymous
     * classes in source order, which the emitted methods preserve. */
    private void verifyAnonymousNumbering(final ClassNode type) {
        final Set<String> declared = new HashSet<>();
        for (final java.util.List<ClassNode> group : anonymousTypes.values())
            for (final ClassNode child : group)
                if (type.name.equals(child.outerClass)) declared.add(child.name);
        int next = 1;
        for (final MethodNode method : type.methods) {
            for (final org.objectweb.asm.tree.AbstractInsnNode instruction : method.instructions) {
                if (instruction.getOpcode() != NEW) continue;
                final String allocated = ((org.objectweb.asm.tree.TypeInsnNode) instruction).desc;
                if (declared.remove(allocated) && !allocated.equals(type.name + "$" + next++))
                    throw unsupported("anonymous type numbering", allocated);
            }
        }
        if (!declared.isEmpty()) throw unsupported("anonymous type allocation", declared.iterator().next());
    }

    private void collectCaptured(final ClassNode type, final InnerClassNode inner,
                                 final ModernDecompiler.ClassBytes resolver) throws IOException {
        final byte[] bytes = resolver.load(inner.name);
        if (bytes == null) throw unsupported("missing local or anonymous type", inner.name);
        final ClassNode child = read(bytes);
        if (!inner.name.equals(child.name) || !type.name.equals(child.outerClass) ||
            child.outerMethod == null || child.outerMethodDesc == null ||
            child.innerClasses.stream().noneMatch(entry -> entry.name.equals(inner.name) &&
                entry.outerName == null && java.util.Objects.equals(inner.innerName, entry.innerName) &&
                entry.access == inner.access))
            throw unsupported("local or anonymous type metadata", inner.name);
        final MethodNode method = type.methods.stream().filter(m -> m.name.equals(child.outerMethod) &&
            m.desc.equals(child.outerMethodDesc)).findFirst().orElseThrow(() -> unsupported("local type owner", inner.name));
        if (inner.innerName == null) {
            // Emitted at its sole allocation. Numbering is verified once all
            // of this class's anonymous types are known.
            anonymousTypes.computeIfAbsent(methodKey(type.name, method), key -> new java.util.ArrayList<>()).add(child);
        }
        else {
            identifier(inner.innerName);
            if (!inner.name.equals(type.name + "$1" + inner.innerName))
                throw unsupported("local type numbering", inner.name);
            final java.util.List<ClassNode> siblings = localTypes.computeIfAbsent(methodKey(type.name, method),
                key -> new java.util.ArrayList<>());
            if (siblings.stream().anyMatch(t -> inner.innerName.equals(typeNames.member(t.name).innerName)))
                throw unsupported("duplicate local type name", inner.name);
            siblings.add(child);
            typeNames.addLocalType(child.name, inner.innerName);
        }
        typeNames.addCapture(new CapturedLocalType(child, inner, type, method, typeNames.capture(type.name)));
        collect(child, resolver);
    }

    /** Local enum switch tables cannot name their enum from the enclosing
     * class. Move the verified compiler helper into the declaring method,
     * keeping its own static initialization and (for ECJ) volatile cache. */
    private static final class ScopedSwitchTable {
        final EnumSwitchTable table;
        final String simpleName;
        ScopedSwitchTable(final EnumSwitchTable table, final String simpleName) {
            this.table = table;
            this.simpleName = simpleName;
        }
    }

    private MethodNode localOwner(final String enumOwner, final String expectedClass) {
        final ClassNode local = types.get(enumOwner);
        if (local == null || !expectedClass.equals(local.outerClass) || (local.access & ACC_ENUM) == 0)
            throw unsupported("local enum switch owner", enumOwner);
        return types.get(expectedClass).methods.stream().filter(m -> m.name.equals(local.outerMethod) &&
            m.desc.equals(local.outerMethodDesc)).findFirst().orElseThrow(() -> unsupported("local enum owner method", enumOwner));
    }

    private void prepareScopedSwitchTables() {
        final Set<String> occupied = new HashSet<>();
        for (final ClassNode type : types.values()) {
            occupied.add(type.name.substring(type.name.lastIndexOf('/') + 1));
            for (final InnerClassNode inner : type.innerClasses)
                if (inner.innerName != null) occupied.add(inner.innerName);
            for (final FieldNode field : type.fields) occupied.add(field.name);
        }
        for (final JavacEnumSwitchMap map : javacSwitchMaps.values()) occupied.add(map.simpleName);
        int suffix = 0;
        for (final ClassNode type : types.values()) {
            for (final FieldNode field : type.fields) {
                if (!field.name.startsWith("$SWITCH_TABLE$") || (field.access & ACC_SYNTHETIC) == 0) continue;
                final EnumSwitchTable table = new EnumSwitchTable(type, field);
                enumSwitchTables.put(field, table);
                if (!typeNames.isLocalType(table.enumOwner())) {
                    typeNames.addSwitchTable(type.name, table);
                    continue;
                }
                final MethodNode method = localOwner(table.enumOwner(), type.name);
                verifyScopedReferences(type.name, field.name, table.method, method, false);
                String simpleName;
                do { simpleName = "ProcyonLocalEnumSwitch" + ++suffix; } while (!occupied.add(simpleName));
                scopedSwitchTables.computeIfAbsent(method, key -> new java.util.ArrayList<>())
                    .add(new ScopedSwitchTable(table, simpleName));
                relocatedSwitchMethods.add(table.method);
                typeNames.addLocalSwitchMethod(type.name, table, simpleName);
            }
        }
        for (final JavacEnumSwitchMap map : javacSwitchMaps.values()) {
            MethodNode method = null;
            String scopedEnum = null;
            for (final String enumOwner : map.enumOwners()) {
                if (!typeNames.isLocalType(enumOwner)) continue;
                final MethodNode owner = localOwner(enumOwner, map.enclosing);
                if (method != null && method != owner) throw unsupported("shared local enum switch holder", map.owner);
                method = owner;
                scopedEnum = enumOwner;
            }
            if (method == null) continue;
            verifyScopedReferences(map.owner, null, types.get(map.owner).methods.get(0), method, true);
            map.localScope(scopedEnum);
            scopedJavacMaps.computeIfAbsent(method, key -> new java.util.ArrayList<>()).add(map);
        }
    }

    private void verifyScopedReferences(final String owner, final String field, final MethodNode helper,
                                        final MethodNode lexicalOwner, final boolean holder) {
        for (final ClassNode type : types.values()) for (final MethodNode method : type.methods) {
            if (method == helper) continue;
            for (final org.objectweb.asm.tree.AbstractInsnNode instruction : method.instructions) {
                if (instruction instanceof org.objectweb.asm.tree.FieldInsnNode) {
                    final org.objectweb.asm.tree.FieldInsnNode f = (org.objectweb.asm.tree.FieldInsnNode) instruction;
                    if (owner.equals(f.owner) && (holder || field.equals(f.name)) &&
                        (!holder || method != lexicalOwner || f.getOpcode() != GETSTATIC))
                        throw unsupported("out-of-scope switch field", f.name);
                }
                else if (instruction instanceof org.objectweb.asm.tree.MethodInsnNode) {
                    final org.objectweb.asm.tree.MethodInsnNode call = (org.objectweb.asm.tree.MethodInsnNode) instruction;
                    if (owner.equals(call.owner) && (holder || helper.name.equals(call.name)) &&
                        (holder || method != lexicalOwner || call.getOpcode() != INVOKESTATIC || !helper.desc.equals(call.desc)))
                        throw unsupported("out-of-scope switch helper", call.name);
                }
                else if (instruction instanceof org.objectweb.asm.tree.LdcInsnNode)
                    checkSwitchHandle(((org.objectweb.asm.tree.LdcInsnNode) instruction).cst, owner, field, holder);
                else if (instruction instanceof org.objectweb.asm.tree.InvokeDynamicInsnNode) {
                    final org.objectweb.asm.tree.InvokeDynamicInsnNode call = (org.objectweb.asm.tree.InvokeDynamicInsnNode) instruction;
                    checkSwitchHandle(call.bsm, owner, field, holder);
                    for (final Object argument : call.bsmArgs) checkSwitchHandle(argument, owner, field, holder);
                }
            }
        }
    }

    private static void checkSwitchHandle(final Object constant, final String owner, final String field, final boolean holder) {
        if (constant instanceof org.objectweb.asm.Handle) {
            final org.objectweb.asm.Handle handle = (org.objectweb.asm.Handle) constant;
            if (owner.equals(handle.getOwner()) && (holder || field.equals(handle.getName())))
                throw unsupported("switch helper handle", handle.getName());
        }
        else if (constant instanceof org.objectweb.asm.ConstantDynamic) {
            final org.objectweb.asm.ConstantDynamic dynamic = (org.objectweb.asm.ConstantDynamic) constant;
            checkSwitchHandle(dynamic.getBootstrapMethod(), owner, field, holder);
            for (int i = 0; i < dynamic.getBootstrapMethodArgumentCount(); i++)
                checkSwitchHandle(dynamic.getBootstrapMethodArgument(i), owner, field, holder);
        }
    }

    private void emitScopedSwitchTables(final MethodNode method, final StringBuilder out) {
        for (final ScopedSwitchTable scoped : scopedSwitchTables.getOrDefault(method, java.util.Collections.emptyList())) {
            out.append("        final class ").append(scoped.simpleName).append(" {\n");
            final StringBuilder helper = new StringBuilder();
            scoped.table.emit(helper, typeNames);
            for (final String line : helper.toString().split("\n")) out.append("        ").append(line).append('\n');
            out.append("        }\n");
        }
        for (final JavacEnumSwitchMap map : scopedJavacMaps.getOrDefault(method, java.util.Collections.emptyList())) {
            final StringBuilder helper = new StringBuilder();
            map.emit(helper, typeNames);
            for (final String line : helper.toString().split("\n")) out.append("    ").append(line).append('\n');
        }
    }

    private void emitType(final ClassNode type, final StringBuilder output, final String indent) {
        final InnerClassNode member = typeNames.member(type.name);
        final EnclosingInstance enclosing = typeNames.enclosingInstance(type.name);
        final CapturedLocalType capture = typeNames.capture(type.name);
        final boolean anonymous = capture != null && capture.anonymous;
        final boolean isLocal = typeNames.isLocalType(type.name);
        final Set<String> previousScope = typeNames.localScope(isLocal ?
            java.util.Collections.singleton(type.name) : java.util.Collections.emptySet());
        final boolean isEnum = (type.access & ACC_ENUM) != 0;
        final boolean isRecord = (type.access & ACC_RECORD) != 0;
        final boolean isInterface = (type.access & ACC_INTERFACE) != 0;
        final int access = member == null ? type.access : member.access;
        final boolean isAnnotation = (type.access & ACC_ANNOTATION) != 0;
        // Records, enums and anonymous classes keep their own, stricter shapes.
        final boolean declaredTypes = !isRecord && !isEnum && !anonymous;
        if (type.superName == null || (!isLocal && !anonymous && type.outerClass != null) ||
            (type.nestHostClass != null && member == null) ||
            (!isRecord && !empty(type.recordComponents)) ||
            // An anonymous class has no declaration to annotate.
            (anonymous && !declarationAnnotations(type).isEmpty()) ||
            (!declaredTypes && (!empty(type.visibleTypeAnnotations) || !empty(type.invisibleTypeAnnotations))) ||
            !empty(type.attrs) ||
            (type.access & ~((deprecated(type) ? ACC_DEPRECATED : 0) | ACC_PUBLIC | ACC_FINAL | ACC_SUPER | ACC_ABSTRACT | ACC_INTERFACE | ACC_RECORD | ACC_ENUM | ACC_ANNOTATION)) != 0 ||
            (access & ~((deprecated(type) ? ACC_DEPRECATED : 0) | ACC_PUBLIC | ACC_PROTECTED | ACC_PRIVATE | ACC_STATIC | ACC_FINAL |
                        ACC_SUPER | ACC_ABSTRACT | ACC_INTERFACE | ACC_RECORD | ACC_ENUM | ACC_ANNOTATION)) != 0 ||
            (member != null && ((!isLocal && !anonymous && member.outerName == null) ||
                (!anonymous && member.innerName == null) || ((access & ACC_STATIC) == 0 && enclosing == null && capture == null))) ||
            (isInterface && !"java/lang/Object".equals(type.superName)))
            throw unsupported("class structure", type.name);

        final EnumLowering enumType = isEnum ? new EnumLowering(type, types, typeNames, javacSwitchMaps.keySet()) : null;
        if (isEnum) {
            enumType.verifyReferences(types.values(), type);
            usedEnumSentinels.addAll(enumType.constructorSentinels);
        }
        final RecordLowering record = isRecord ? new RecordLowering(type, access, typeNames) : null;
        final DeclaredTypes.ClassDeclaration declaration = declaredTypes ? DeclaredTypes.declaration(type, typeNames) : null;
        final java.util.Map<String, Type> classVariables = declaration != null ? declaration.variables :
            isRecord ? record.signature.variables : java.util.Collections.emptyMap();
        final String simpleName = member == null ? type.name.substring(type.name.lastIndexOf('/') + 1) : member.innerName;
        if (!anonymous) identifier(simpleName);
        final StringBuilder out = new StringBuilder();
        if (!anonymous) {
            for (final AnnotationNode annotation : declarationAnnotations(type))
                out.append(DeclaredTypes.annotation(annotation, typeNames)).append('\n');
            modifiers(out, access & ~(ACC_SUPER | ACC_DEPRECATED | (isLocal ? ACC_STATIC : 0) |
                // A member interface is implicitly static.
                (isInterface ? ACC_ABSTRACT | ACC_STATIC : 0) |
                (isRecord || isEnum ? ACC_RECORD | ACC_ENUM | ACC_FINAL | ACC_STATIC | ACC_ABSTRACT : 0)));
            if (!isEnum && !empty(type.permittedSubclasses)) out.append("sealed ");
            else if (!isRecord && !isEnum && (type.access & ACC_FINAL) == 0 && hasSealedParent(type))
                out.append("non-sealed ");
            out.append(isRecord ? "record " : isEnum ? "enum " : isAnnotation ? "@interface " :
                isInterface ? "interface " : "class ").append(simpleName);
            if (declaration != null) out.append(declaration.formals);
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
                out.append(" extends ").append(declaration.superclass);
            if (!type.interfaces.isEmpty() && !isAnnotation) {
                out.append(isInterface ? " extends " : " implements ");
                for (int i = 0; i < type.interfaces.size(); i++) {
                    if (i != 0) out.append(", ");
                    out.append(isRecord ? record.signature.interfaces.get(i) : declaration != null ? declaration.interfaces.get(i) :
                        typeNames.javaType(Type.getObjectType(type.interfaces.get(i))));
                }
            }
            if (!isEnum && !empty(type.permittedSubclasses)) {
                out.append(" permits ");
                for (int i = 0; i < type.permittedSubclasses.size(); i++) {
                    if (i != 0) out.append(", ");
                    out.append(typeNames.javaType(Type.getObjectType(type.permittedSubclasses.get(i))));
                }
            }
        }
        out.append(anonymous ? "{\n" : " {\n");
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
        final java.util.List<EnumSwitchTable> declaredTables = new java.util.ArrayList<>();
        int tablePosition = -1;
        final Set<String> instanceFinals = new HashSet<>();
        final Map<String, String> constructorDelegations = new LinkedHashMap<>();
        for (final FieldNode field : type.fields) {
            if (field.name.startsWith("$SWITCH_TABLE$") && (field.access & ACC_SYNTHETIC) != 0) {
                final EnumSwitchTable table = enumSwitchTables.get(field);
                if (!relocatedSwitchMethods.contains(table.method)) {
                    declaredTables.add(table);
                    tablePosition = out.length();
                }
                switchTableMethods.add(table.method);
                continue;
            }
            if (capture != null && capture.capture(field.name, field.desc) != null) continue;
            if (enclosing != null && field == enclosing.field) continue;
            if ((enclosing != null || capture != null) && type.version < V16 && (field.access & ACC_STATIC) != 0 &&
                ((field.access & ACC_FINAL) == 0 || field.value == null))
                throw unsupported("pre-Java 16 static inner member field", field.name);
            if ((isRecord && record.implicit(field)) || (isEnum && enumType.implicit(field))) continue;
            if (!declaredTypes && (field.signature != null || !empty(field.visibleTypeAnnotations) ||
                    !empty(field.invisibleTypeAnnotations)) ||
                !empty(field.visibleAnnotations) || !empty(field.invisibleAnnotations) || !empty(field.attrs) ||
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
            out.append(declaredTypes ? DeclaredTypes.field(field, typeNames,
                (field.access & ACC_STATIC) != 0 ? java.util.Collections.emptyMap() : classVariables) :
                typeNames.javaType(fieldType)).append(' ').append(field.name);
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
        final int helperPosition = out.length();
        if (isEnum) enumType.emitConstructor(out, simpleName, typeNames);
        boolean constructor = isRecord || isEnum || capture != null;
        final Map<String, int[]> helpers = new LinkedHashMap<>();
        final java.util.Map<String, String> variableFields = declaredTypes ?
            variableFields(type, classVariables) : java.util.Collections.emptyMap();
        final java.util.Map<String, java.util.Map<Integer, String>> variableArguments = declaredTypes ?
            variableParameters(type, classVariables) : java.util.Collections.emptyMap();
        for (final MethodNode method : type.methods) {
            typeNames.localScope(isLocal ? java.util.Collections.singleton(type.name) : java.util.Collections.emptySet());
            // Every call to such a bridge is written as the field expression.
            if (FieldAccessor.of(type, method) != null) continue;
            if (switchTableMethods.contains(method) || (isRecord && record.implicit(method)) || (isEnum && enumType.implicit(method)) || typeNames.deserializationAdapter(method)) continue;
            final boolean capturedConstructor = capture != null && "<init>".equals(method.name);
            // javac regenerates these from the parameterized supertype.
            if (typeNames.regeneratedBridge(type, method)) continue;
            if (enclosing != null && enclosing.accessor(method.name, method.desc)) continue;
            // javac regenerates private constructor bridges for the calls.
            if (typeNames.constructorAccessor(type.name, method.desc) != null) {
                // Its last argument is the tag which the sentinel only types.
                final Type[] tagged = Type.getArgumentTypes(method.desc);
                usedEnumSentinels.add(tagged[tagged.length - 1].getInternalName());
                continue;
            }
            // Every call of these is written as what they stand for.
            if (inlinedHelper(type, method)) continue;
            final boolean hoistedAccessor = typeNames.hoistedAccessor(type.name, method.name, method.desc);
            if ((enclosing != null || capture != null) && type.version < V16 && (method.access & ACC_STATIC) != 0 &&
                !hoistedAccessor)
                throw unsupported("pre-Java 16 static inner member method", method.name);
            final boolean lambdaHelper = typeNames.lambdaHelper(type.name, method);
            final boolean fieldAccessor = syntheticAccessor(type, method);
            final int hiddenParameters = capturedConstructor ? capture.leadingArguments() :
                enclosing != null && "<init>".equals(method.name) ? 1 : 0;
            final int trailingCaptures = capturedConstructor ? capture.trailingArguments() : 0;
            final java.util.List<AnnotationNode> annotations = all(method.visibleAnnotations, method.invisibleAnnotations);
            final boolean parameterAnnotated = method.visibleParameterAnnotations != null ||
                method.invisibleParameterAnnotations != null;
            final boolean deprecated = annotations.stream().anyMatch(a -> "Ljava/lang/Deprecated;".equals(a.desc));
            if ((!declaredTypes && (!empty(method.visibleTypeAnnotations) || !empty(method.invisibleTypeAnnotations))) ||
                repeatsTypeAnnotation(method, annotations) ||
                // Hidden parameters would shift the positions of the annotations.
                (parameterAnnotated && (hiddenParameters != 0 || trailingCaptures != 0 ||
                    !annotatesEveryParameter(method))) ||
                !empty(method.attrs) ||
                (method.access & ~((deprecated ? ACC_DEPRECATED : 0) | ACC_PUBLIC | ACC_PROTECTED | ACC_PRIVATE | ACC_STATIC | ACC_FINAL |
                                   ACC_SYNCHRONIZED | ACC_STRICT | ACC_ABSTRACT | ACC_VARARGS | (lambdaHelper || fieldAccessor ? ACC_SYNTHETIC : 0))) != 0)
                throw unsupported("method declaration", method.name);
            if (isInterface && lambdaHelper && (method.access & ACC_PRIVATE) != 0 && type.version < V9)
                throw unsupported("Java 8 private interface lambda helper", method.name);
            // Local declarations belong to the body, not the method's
            // signature. Validate erased types before adding body scope.
            typeNames.validateLocalScope(Type.getReturnType(method.desc));
            for (final Type parameter : Type.getArgumentTypes(method.desc)) typeNames.validateLocalScope(parameter);
            if (!empty(method.exceptions)) for (final String exception : method.exceptions)
                typeNames.validateLocalScope(Type.getObjectType(exception));
            final MethodSignature signature = declaredTypes || method.signature == null || capturedConstructor ? null :
                MethodSignature.parse(method, typeNames, classVariables);
            // Hidden parameters would shift the positions of a declaration.
            final DeclaredTypes.MethodDeclaration declared = declaredTypes && !capturedConstructor &&
                hiddenParameters == 0 && !"<clinit>".equals(method.name) ? DeclaredTypes.method(method, typeNames,
                (method.access & ACC_STATIC) != 0 ? java.util.Collections.emptyMap() : classVariables) : null;
            if (declared == null && declaredTypes && !capturedConstructor && (method.signature != null ||
                    !empty(method.visibleTypeAnnotations) || !empty(method.invisibleTypeAnnotations)))
                throw unsupported("generic or annotated hidden parameter", method.name);
            final boolean abstractMethod = (method.access & ACC_ABSTRACT) != 0;
            java.util.List<String> parameterNames = isRecord && method == record.canonical ?
                record.components.stream().map(c -> c.name).collect(java.util.stream.Collectors.toList()) :
                typeNames.captureParameterNames(type.name, method);
            if (parameterNames.isEmpty()) parameterNames = debugParameterNames(method);
            final java.util.List<ClassNode> methodLocals = localTypes.getOrDefault(methodKey(type.name, method),
                java.util.Collections.emptyList());
            final Set<String> scope = new HashSet<>();
            if (isLocal) scope.add(type.name);
            for (final ClassNode local : methodLocals) scope.add(local.name);
            typeNames.localScope(scope);
            for (final ClassNode anonymousType : anonymousTypes.getOrDefault(methodKey(type.name, method),
                    java.util.Collections.emptyList())) {
                final StringBuilder body = new StringBuilder();
                emitType(anonymousType, body, "");
                typeNames.anonymousBody(anonymousType.name, body.toString().trim());
            }
            final ILFunction function = abstractMethod ? null :
                new ILReader(type.name, type.superName, method, typeNames, parameterNames,
                    localTables.get(method), reservedNames())
                    .returning(declared != null && declared.genericReturn ? declared.returnType : null)
                    .storing(variableFields, parameterTypes(method, declared, parameterNames), variableArguments)
                    .throwing(variableExceptions(method, declared)).read();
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
                if (!isRecord && function.constructorInvocation == null && Type.getArgumentTypes(method.desc).length == hiddenParameters + trailingCaptures &&
                    annotations.isEmpty() && empty(method.exceptions) && method.access == (access & (ACC_PUBLIC | ACC_PROTECTED | ACC_PRIVATE)) &&
                    type.methods.stream().filter(m -> "<init>".equals(m.name)).count() == 1 &&
                    function.locals.isEmpty() && function.body.size() == 1 &&
                    function.body.get(0) instanceof ILFunction.Return)
                    continue;
            }
            if (capturedConstructor && anonymous) {
                // Source anonymous classes have instance initializers, never
                // named constructors. Preserve exactly the remaining body.
                if (function.body.isEmpty() || !(function.body.get(function.body.size() - 1) instanceof ILFunction.Return) ||
                    function.blocks.stream().filter(b -> b.statements.stream().anyMatch(st -> st instanceof ILFunction.Return)).count() != 1)
                    throw unsupported("anonymous initializer exits", type.name);
                if (function.locals.isEmpty() && function.body.size() == 1) continue;
                out.append("    {\n");
                ILFunction.emitAll(function.locals, out, "        ");
                ILFunction.emitAll(function.body.subList(0, function.body.size() - 1), out, "        ");
                out.append("    }\n");
                continue;
            }
            final Integer line = sourceLines.get(method);
            if (line != null && !lambdaHelper) out.append(MARK).append(line).append(MARK);
            final int methodStart = out.length();
            if (lambdaHelper) helpers.put(typeNames.methodName(type.name, method.name, method.desc),
                new int[] { methodStart, 0 });
            for (final AnnotationNode annotation : annotations)
                out.append("    ").append(DeclaredTypes.annotation(annotation, typeNames)).append('\n');
            out.append("    ");
            if (function != null && codeTypeAnnotations(method))
                out.append("// Type annotations inside this method body are not reconstructed.\n    ");
            if (overridesObject(type, method)) out.append("@Override\n    ");
            modifiers(out, method.access & ~(isInterface ? ACC_ABSTRACT : 0));
            if (isInterface && !abstractMethod && (method.access & (ACC_STATIC | ACC_PRIVATE)) == 0) out.append("default ");
            if (declared != null && !declared.formals.isEmpty()) out.append(declared.formals).append(' ');
            if (function != null && function.constructor) {
                constructor = true;
                out.append(simpleName);
            }
            else {
                out.append(declared != null ? declared.returnType :
                    signature == null ? typeNames.javaType(Type.getReturnType(method.desc)) : signature.returnType)
                    .append(' ').append(typeNames.methodName(type.name, method.name, method.desc));
            }
            out.append('(');
            final Type[] parameters = Type.getArgumentTypes(method.desc);
            for (int i = hiddenParameters; i < parameters.length - trailingCaptures; i++) {
                if (i != hiddenParameters) out.append(", ");
                String parameterType = declared != null ? declared.parameters.get(i) :
                    signature == null ? typeNames.javaType(parameters[i]) : signature.parameters.get(i);
                if ((method.access & ACC_VARARGS) != 0 && i == parameters.length - 1) {
                    if (!parameterType.endsWith("[]")) throw unsupported("varargs parameter", method.name);
                    parameterType = parameterType.substring(0, parameterType.length() - 2) + "...";
                }
                if (parameterAnnotated) {
                    for (final AnnotationNode annotation : all(
                            at(method.visibleParameterAnnotations, i), at(method.invisibleParameterAnnotations, i)))
                        out.append(DeclaredTypes.annotation(annotation, typeNames)).append(' ');
                }
                out.append(parameterType).append(' ').append(parameterNames.isEmpty() ? "p" + i : parameterNames.get(i));
            }
            out.append(')');
            if (!empty(method.exceptions)) {
                out.append(" throws ");
                for (int i = 0; i < method.exceptions.size(); i++) {
                    if (i != 0) out.append(", ");
                    out.append(declared != null ? declared.exceptions.get(i) :
                        typeNames.javaType(Type.getObjectType(method.exceptions.get(i))));
                }
            }
            if (isAnnotation && method.annotationDefault != null)
                out.append(" default ").append(DeclaredTypes.value(method.annotationDefault, typeNames));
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
            emitScopedSwitchTables(method, out);
            ILFunction.emitAll(function.locals, out, "        ");
            final int size = function.body.size();
            final boolean implicitReturn = function.constructor && size > 0 &&
                function.body.get(size - 1) instanceof ILFunction.Return;
            ILFunction.emitAll(function.body.subList(0, implicitReturn ? size - 1 : size), out, "        ");
            out.append("    }\n");
            if (lambdaHelper && typeNames.wasInlined(method))
                helpers.get(typeNames.methodName(type.name, method.name, method.desc))[1] = out.length();
            if (hoistedAccessor) {
                hoisted.append(out.substring(methodStart));
                out.setLength(methodStart);
            }
        }
        removeInlined(out, helpers);
        // Only now is it known which compiler tables the methods still read.
        final StringBuilder tables = new StringBuilder();
        for (final EnumSwitchTable table : declaredTables)
            if (table.used) table.emit(tables, typeNames);
        if (tables.length() != 0) out.insert(tablePosition, tables);
        if (!instanceFinals.isEmpty()) FinalFieldInitialization.validateDelegation(constructorDelegations);
        if (!constructor && !isInterface) throw unsupported("missing constructor", type.name);
        // javac writes record member declarations in reverse order. Retain
        // that order for record owners; ordinary classes retain the stable
        // name order used by the initial emitter.
        final java.util.List<InnerClassNode> children = type.innerClasses.stream()
            .filter(inner -> type.name.equals(inner.outerName) && inner.innerName != null)
            .collect(java.util.stream.Collectors.toList());
        if (isRecord) java.util.Collections.reverse(children);
        else children.sort(java.util.Comparator.comparing(inner -> inner.innerName));
        placeMembers(out, children);
        for (final JavacEnumSwitchMap map : javacSwitchMaps.values())
            if (type.name.equals(map.enclosing) && !map.isLocal() && map.used) map.emit(out, typeNames);
        if (enclosing != null && enclosing.field != null && enclosing.used)
            out.insert(helperPosition, "    private " + typeNames.javaType(Type.getObjectType(enclosing.outer)) +
                " " + enclosing.helper + "() { return " + enclosing.outerSimpleName + ".this; }\n");
        out.append("}\n");
        if (isRecord && member != null && out.toString().endsWith(" {\n}\n"))
            output.append(indent).append(out.substring(0, out.length() - 3)).append("}\n");
        else for (final String line : out.toString().split("\n"))
            output.append(indent).append(line).append('\n');
        typeNames.localScope(previousScope);
    }

    private boolean overridesObject(final ClassNode type, final MethodNode method) {
        return "java/lang/Object".equals(type.superName) && (type.access & ACC_INTERFACE) == 0 &&
            method.access == ACC_PUBLIC && (method.name.equals("toString") && method.desc.equals("()Ljava/lang/String;") ||
            method.name.equals("hashCode") && method.desc.equals("()I") ||
            method.name.equals("equals") && method.desc.equals("(Ljava/lang/Object;)Z")) &&
            types.keySet().stream().noneMatch(name -> name.endsWith("Override"));
    }

    private static final char MARK = '\u0001';

    /** Put each member type before the first method which follows it in the
     * source, as far as the line numbers tell. */
    private void placeMembers(final StringBuilder out, final java.util.List<InnerClassNode> children) {
        final Map<InnerClassNode, Integer> starts = new java.util.IdentityHashMap<>();
        for (final InnerClassNode child : children) {
            final Integer line = firstLine(types.get(child.name));
            if (line != null) starts.put(child, line);
        }
        final java.util.List<InnerClassNode> ordered = new java.util.ArrayList<>(children);
        // A member without line numbers goes just before its first implementation.
        final Set<InnerClassNode> inferred = new HashSet<>();
        for (final InnerClassNode child : children) {
            if (starts.containsKey(child)) continue;
            for (final InnerClassNode other : children) {
                final Integer line = firstLine(types.get(other.name));
                if (line != null && types.get(other.name).interfaces.contains(child.name) &&
                    (!starts.containsKey(child) || line < starts.get(child))) {
                    starts.put(child, line);
                    inferred.add(child);
                }
            }
        }
        if (starts.size() == children.size())
            ordered.sort(java.util.Comparator.<InnerClassNode, Integer>comparing(starts::get)
                .thenComparing(child -> !inferred.contains(child)));
        final java.util.List<String> texts = new java.util.ArrayList<>();
        for (final InnerClassNode child : ordered) {
            final StringBuilder text = new StringBuilder();
            emitType(types.get(child.name), text, "    ");
            texts.add(text.toString());
        }
        // Markers alternate with text: before, line, method, line, method, ...
        final String[] parts = out.toString().split(String.valueOf(MARK), -1);
        final StringBuilder result = new StringBuilder(parts[0]);
        int next = 0;
        for (int i = 1; i + 1 < parts.length; i += 2) {
            final int line = Integer.parseInt(parts[i]);
            while (next < ordered.size() && starts.containsKey(ordered.get(next)) && starts.get(ordered.get(next)) < line)
                result.append(texts.get(next++));
            result.append(parts[i + 1]);
        }
        while (next < ordered.size()) result.append(texts.get(next++));
        out.setLength(0);
        out.append(result);
    }

    private Integer firstLine(final ClassNode type) {
        Integer first = null;
        for (final MethodNode method : type.methods) {
            final Integer line = sourceLines.get(method);
            if (line != null && (first == null || line < first)) first = line;
        }
        return first;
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

    /** Preserve exact pre-nestmate javac/ECJ private-field accessors as ordinary
     * source methods. Do not silently drop synthetic methods or bridges. */
    private static boolean inlinedHelper(final ClassNode owner, final MethodNode method) {
        return FieldAccessor.of(owner, method) != null || CompilerHelper.forwarded(owner, method) != null ||
            CompilerHelper.concatenation(owner, method) != null;
    }

    /** The pre-nestmate bridge to a private member: straight-line code which
     * touches only private members of its own class. It is emitted in full, as
     * the inner classes keep calling it. */
    private static boolean syntheticAccessor(final ClassNode owner, final MethodNode method) {
        if (method.access != (ACC_STATIC | ACC_SYNTHETIC) || !method.name.matches("access\\$[0-9]+") ||
            !method.tryCatchBlocks.isEmpty() || method.signature != null) return false;
        final BlockBuilder graph = new BlockBuilder(method);
        if (graph.starts.size() != 1) return false;
        boolean member = false;
        for (final org.objectweb.asm.tree.AbstractInsnNode instruction : graph.code) {
            final int opcode = instruction.getOpcode();
            if (instruction instanceof org.objectweb.asm.tree.FieldInsnNode) {
                if (!privateAccessorField(owner, (org.objectweb.asm.tree.FieldInsnNode) instruction)) return false;
                member = true;
            }
            else if (instruction instanceof org.objectweb.asm.tree.MethodInsnNode) {
                if (!privateAccessorMethod(owner, (org.objectweb.asm.tree.MethodInsnNode) instruction)) return false;
                member = true;
            }
            else if (!(opcode >= ILOAD && opcode <= ALOAD || opcode >= ACONST_NULL && opcode <= LDC ||
                       opcode >= DUP && opcode <= DUP2_X2 || opcode >= IADD && opcode <= LXOR ||
                       opcode >= I2L && opcode <= I2S || opcode >= IRETURN && opcode <= RETURN)) return false;
        }
        return member;
    }

    private static boolean privateAccessorMethod(final ClassNode owner,
                                                 final org.objectweb.asm.tree.MethodInsnNode call) {
        if (!owner.name.equals(call.owner) || call.name.startsWith("<")) return false;
        for (final MethodNode declaration : owner.methods)
            if (declaration.name.equals(call.name) && declaration.desc.equals(call.desc))
                return (declaration.access & ACC_PRIVATE) != 0 &&
                    ((declaration.access & ACC_STATIC) != 0) == (call.getOpcode() == INVOKESTATIC);
        return false;
    }

    private static boolean privateAccessorField(final ClassNode owner, final org.objectweb.asm.tree.FieldInsnNode field) {
        if (!owner.name.equals(field.owner)) return false;
        final boolean isStatic = field.getOpcode() == GETSTATIC || field.getOpcode() == PUTSTATIC;
        final boolean write = field.getOpcode() == PUTFIELD || field.getOpcode() == PUTSTATIC;
        for (final FieldNode declaration : owner.fields)
            if (declaration.name.equals(field.name) && declaration.desc.equals(field.desc))
                return (declaration.access & ACC_PRIVATE) != 0 &&
                    ((declaration.access & ACC_STATIC) != 0) == isStatic &&
                    (!write || (declaration.access & ACC_FINAL) == 0);
        return false;
    }

    /** Erasure loses what a value stored into such a field has to be cast to. */
    private java.util.Map<String, String> variableFields(final ClassNode type,
            final java.util.Map<String, Type> variables) {
        final java.util.Map<String, String> result = new java.util.HashMap<>();
        for (final FieldNode field : type.fields) {
            if (field.signature == null) continue;
            final String declared = DeclaredTypes.field(field, typeNames, variables);
            if (variables.containsKey(declared.replace("[]", ""))) result.put(field.name, declared);
        }
        return result;
    }

    /** The parameters declared as a class type variable or an array of one, by method. */
    private java.util.Map<String, java.util.Map<Integer, String>> variableParameters(final ClassNode type,
            final java.util.Map<String, Type> variables) {
        final java.util.Map<String, java.util.Map<Integer, String>> result = new java.util.HashMap<>();
        for (final MethodNode method : type.methods) {
            // A method's own type variables could hide those of the class.
            if (method.signature == null || method.signature.startsWith("<") ||
                (method.access & (ACC_STATIC | ACC_BRIDGE | ACC_SYNTHETIC)) != 0 || "<init>".equals(method.name))
                continue;
            final DeclaredTypes.MethodDeclaration declared = DeclaredTypes.method(method, typeNames, variables);
            for (int i = 0; i < declared.parameters.size(); i++) {
                final String parameter = declared.parameters.get(i);
                if (variables.containsKey(parameter.replace("[]", "")))
                    result.computeIfAbsent(method.name + method.desc, key -> new java.util.HashMap<>())
                        .put(i, parameter);
            }
        }
        return result;
    }

    /** The type variables in a throws clause, keyed by the erasure they are thrown as. */
    private java.util.Map<String, String> variableExceptions(final MethodNode method,
            final DeclaredTypes.MethodDeclaration declared) {
        final java.util.Map<String, String> result = new java.util.HashMap<>();
        if (declared == null || method.exceptions == null) return result;
        final Set<String> written = new HashSet<>();
        for (int i = 0; i < declared.exceptions.size(); i++) {
            final String erasure = method.exceptions.get(i);
            if (declared.exceptions.get(i).equals(typeNames.javaType(Type.getObjectType(erasure))))
                written.add(erasure);
            else result.put(erasure, declared.exceptions.get(i));
        }
        // An erasure which is also declared as itself needs no cast.
        result.keySet().removeAll(written);
        return result;
    }

    private static java.util.Map<String, String> parameterTypes(final MethodNode method,
            final DeclaredTypes.MethodDeclaration declared, final java.util.List<String> names) {
        final java.util.Map<String, String> result = new java.util.HashMap<>();
        if (declared != null)
            for (int i = 0; i < declared.parameters.size(); i++)
                result.put(names.isEmpty() ? "p" + i : names.get(i), declared.parameters.get(i));
        return result;
    }

    private static java.util.List<AnnotationNode> declarationAnnotations(final ClassNode type) {
        return all(type.visibleAnnotations, type.invisibleAnnotations);
    }

    /** The flag ASM adds for the attribute, which only the annotation can write back. */
    private static boolean deprecated(final ClassNode type) {
        return declarationAnnotations(type).stream().anyMatch(a -> "Ljava/lang/Deprecated;".equals(a.desc));
    }

    private static java.util.List<AnnotationNode> all(final java.util.List<AnnotationNode> visible,
            final java.util.List<AnnotationNode> invisible) {
        final java.util.List<AnnotationNode> result = new java.util.ArrayList<>();
        if (visible != null) result.addAll(visible);
        if (invisible != null) result.addAll(invisible);
        return result;
    }

    private static java.util.List<AnnotationNode> at(final java.util.List<AnnotationNode>[] parameters,
            final int index) {
        return parameters == null ? null : parameters[index];
    }

    /** A compiler which hides a leading parameter annotates fewer of them than the descriptor lists. */
    private static boolean annotatesEveryParameter(final MethodNode method) {
        final int count = Type.getArgumentTypes(method.desc).length;
        return covers(method.visibleParameterAnnotations, method.visibleAnnotableParameterCount, count) &&
            covers(method.invisibleParameterAnnotations, method.invisibleAnnotableParameterCount, count);
    }

    private static boolean covers(final java.util.List<AnnotationNode>[] parameters, final int annotable,
            final int count) {
        return parameters == null || (parameters.length == count && (annotable == 0 || annotable == count));
    }

    /** An annotation for both declarations and type uses is recorded twice, but written once. */
    private static boolean repeatsTypeAnnotation(final MethodNode method, final java.util.List<AnnotationNode> declared) {
        final Set<String> types = new HashSet<>();
        if (method.visibleTypeAnnotations != null)
            method.visibleTypeAnnotations.forEach(a -> types.add(a.desc));
        if (method.invisibleTypeAnnotations != null)
            method.invisibleTypeAnnotations.forEach(a -> types.add(a.desc));
        if (declared.stream().anyMatch(a -> types.contains(a.desc))) return true;
        for (final java.util.List<AnnotationNode>[] parameters : java.util.Arrays.asList(
                method.visibleParameterAnnotations, method.invisibleParameterAnnotations))
            if (parameters != null)
                for (final java.util.List<AnnotationNode> annotations : parameters)
                    if (annotations != null && annotations.stream().anyMatch(a -> types.contains(a.desc))) return true;
        return false;
    }

    /** Source parameter names from the debug information, or nothing when any
     * could obscure a name which the emitted body relies on. */
    /** Drop helpers whose every use became the helper's own body. Each entry
     * holds the start and, for an inlined helper, the end of its declaration. */
    private static void removeInlined(final StringBuilder out, final Map<String, int[]> helpers) {
        boolean removed = true;
        while (removed) {
            removed = false;
            for (final java.util.Iterator<Map.Entry<String, int[]>> i = helpers.entrySet().iterator(); i.hasNext();) {
                final Map.Entry<String, int[]> helper = i.next();
                final int start = helper.getValue()[0], end = helper.getValue()[1];
                if (end == 0) continue;
                final java.util.regex.Matcher use = java.util.regex.Pattern.compile("(?<![\\w$])" +
                    java.util.regex.Pattern.quote(helper.getKey()) + "(?![\\w$])")
                    .matcher(out.substring(0, start) + out.substring(end));
                if (use.find()) continue;
                out.delete(start, end);
                i.remove();
                for (final int[] other : helpers.values())
                    if (other[0] >= end) {
                        other[0] -= end - start;
                        if (other[1] != 0) other[1] -= end - start;
                    }
                removed = true;
                break;
            }
        }
    }

    private org.objectweb.asm.tree.ClassNode read(final byte[] bytes) {
        final MetadataFile file = new MetadataFile(bytes);
        localTables.putAll(file.locals);
        sourceLines.putAll(file.lines);
        return file.type;
    }

    /** Names which would obscure a package or class at the start of a qualification. */
    private Set<String> reservedNames() {
        final Set<String> reserved = new HashSet<>();
        for (final String name : types.keySet()) {
            final String[] segments = name.split("[/$]");
            reserved.add(segments[0]);
            reserved.add(segments[segments.length - 1]);
        }
        java.util.Collections.addAll(reserved, "java", "javax", "jdk", "com", "org", "net");
        return reserved;
    }

    private java.util.List<String> debugParameterNames(final MethodNode method) {
        final java.util.List<String> result = new java.util.ArrayList<>();
        // Rewritten lambda helpers gain a receiver which has no debug name.
        if (method.parameters == null || method.parameters.size() != Type.getArgumentTypes(method.desc).length)
            return result;
        final Set<String> reserved = reservedNames();
        for (final org.objectweb.asm.tree.ParameterNode parameter : method.parameters) {
            final String name = parameter.name;
            if (name == null || reserved.contains(name) || result.contains(name) ||
                !SourceVersion.isIdentifier(name) || SourceVersion.isKeyword(name))
                return new java.util.ArrayList<>();
            result.add(name);
        }
        return result;
    }

    private static boolean codeTypeAnnotations(final MethodNode method) {
        if (!empty(method.visibleLocalVariableAnnotations) || !empty(method.invisibleLocalVariableAnnotations))
            return true;
        for (final org.objectweb.asm.tree.AbstractInsnNode instruction : method.instructions)
            if (!empty(instruction.visibleTypeAnnotations) || !empty(instruction.invisibleTypeAnnotations)) return true;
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
