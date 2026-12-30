package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.ir.attributes.BootstrapMethodsTableEntry;
import com.strobel.assembler.metadata.*;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.*;
import com.strobel.decompiler.semantics.ResolveResult;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The labels of a {@code SwitchBootstraps.typeSwitch} call site, as they can be written in Java. */
final class TypeSwitchLabels {
    private final DecompilerContext _context;
    private final InvocationExpression _call;
    private final List<Object> _labels;
    private final TypeReference _selectorType;

    private TypeSwitchLabels(final DecompilerContext context, final InvocationExpression call, final List<Object> labels) {
        _context = context;
        _call = call;
        _labels = labels;

        final ResolveResult selector = new JavaResolver(context).apply(call.getArguments().firstOrNullObject());

        _selectorType = selector != null ? selector.getType() : null;
    }

    static TypeSwitchLabels of(final DecompilerContext context, final Expression expression) {
        if (!(expression instanceof InvocationExpression)) {
            return null;
        }
        final InvocationExpression call = (InvocationExpression) expression;
        final DynamicCallSite site = call.getUserData(Keys.DYNAMIC_CALL_SITE);
        if (site == null || !"typeSwitch".equals(site.getBootstrapMethod().getName()) ||
            !"java/lang/runtime/SwitchBootstraps".equals(site.getBootstrapMethod().getDeclaringType().getInternalName()) ||
            call.getArguments().size() != 2 || !(call.getArguments().firstOrNullObject() instanceof IdentifierExpression)) {
            return null;
        }
        return new TypeSwitchLabels(context, call, site.getBootstrapArguments());
    }

    InvocationExpression call() {
        return _call;
    }

    Expression restart() {
        return _call.getArguments().lastOrNullObject();
    }

    int size() {
        return _labels.size();
    }

    /** Returns the type of a type pattern label, or {@code null} if the label is something else. */
    TypeReference type(final int index) {
        final Object label = _labels.get(index);
        if (!(label instanceof TypeReference)) {
            return null;
        }
        final TypeReference type = (TypeReference) label;
        return type.isPrimitive() || "java/lang/Object".equals(type.getInternalName()) ? null : type;
    }

    /**
     * Returns a pattern for a type label whose arm declares no binding: javac drops one which is never read, but
     * the label still needs a name. Returns {@code null} if the type cannot be written here.
     */
    ParameterDeclaration unusedBinding(final int index, final AstNode arm) {
        final TypeReference type = type(index);
        final AstBuilder builder = _context.getUserData(Keys.AST_BUILDER);
        if (type == null || builder == null) {
            return null;
        }
        final Set<String> names = usedNames(arm);
        String name = "ignored";
        for (int i = 2; names.contains(name); ++i) {
            name = "ignored" + i;
        }
        return new ParameterDeclaration(name, builder.convertType(type));
    }

    private static Set<String> usedNames(final AstNode node) {
        AstNode root = node;
        while (root.getParent() != null && !(root instanceof MethodDeclaration)) {
            root = root.getParent();
        }
        final Set<String> names = new HashSet<>();
        for (final AstNode part : root.getDescendantsAndSelf()) {
            if (part instanceof IdentifierExpression) {
                names.add(((IdentifierExpression) part).getIdentifier());
            }
            else if (part instanceof VariableInitializer) {
                names.add(((VariableInitializer) part).getName());
            }
            else if (part instanceof ParameterDeclaration) {
                names.add(((ParameterDeclaration) part).getName());
            }
        }
        return names;
    }

    /** Returns a new expression for a constant label, or {@code null} if the label is not a usable constant. */
    Expression constant(final int index) {
        final Object label = _labels.get(index);
        if (label instanceof String) {
            return isSelector("java/lang/String") ? new PrimitiveExpression(label) : null;
        }
        if (label instanceof Integer) {
            if (isSelector("java/lang/Character")) {
                return new PrimitiveExpression((char) ((Integer) label).intValue());
            }
            return isSelector("java/lang/Integer") || isSelector("java/lang/Short") || isSelector("java/lang/Byte") ?
                   new PrimitiveExpression(label) : null;
        }
        return label instanceof DynamicConstant ? enumConstant((DynamicConstant) label) : null;
    }

    /** Whether the type pattern at {@code index} matches every value which can reach it. */
    boolean isTotal(final int index, final List<Statement> body) {
        final TypeReference type = type(index);
        if (type == null) {
            return false;
        }
        if (_selectorType != null && MetadataHelper.isAssignableFrom(type, _selectorType)) {
            return true;
        }
        return !body.isEmpty() && body.get(0) instanceof VariableDeclarationStatement &&
               ((VariableDeclarationStatement) body.get(0)).getType().toTypeReference() != null &&
               type.isEquivalentTo(((VariableDeclarationStatement) body.get(0)).getType().toTypeReference());
    }

    private boolean isSelector(final String internalName) {
        return _selectorType != null && internalName.equals(_selectorType.getInternalName());
    }

    // javac describes an enum constant as a condy: Enum.EnumDesc.of(ClassDesc.of("pkg.Type"), "NAME").
    private Expression enumConstant(final DynamicConstant constant) {
        final List<Object> description = factoryArguments(constant, "java/lang/Enum$EnumDesc");
        if (description == null || !(description.get(0) instanceof DynamicConstant) || !(description.get(1) instanceof String)) {
            return null;
        }
        final List<Object> owner = factoryArguments((DynamicConstant) description.get(0), "java/lang/constant/ClassDesc");
        final AstBuilder builder = _context.getUserData(Keys.AST_BUILDER);
        if (owner == null || !(owner.get(0) instanceof String) || builder == null || _context.getCurrentType() == null) {
            return null;
        }
        final TypeReference reference = _context.getCurrentType().getResolver().lookupType(((String) owner.get(0)).replace('.', '/'));
        final TypeDefinition type = reference != null ? reference.resolve() : null;
        if (type == null) {
            return null;
        }
        for (final FieldDefinition field : type.getDeclaredFields()) {
            if (field.isEnumConstant() && field.getName().equals(description.get(1))) {
                return builder.convertType(type).member(field);
            }
        }
        return null;
    }

    /** Returns the arguments of a constant built by {@code owner.of(...)} through {@code ConstantBootstraps.invoke}. */
    private static List<Object> factoryArguments(final DynamicConstant constant, final String owner) {
        final BootstrapMethodsTableEntry bootstrap = constant.getBootstrapMethod();
        if (bootstrap == null || !"invoke".equals(bootstrap.getMethod().getName()) ||
            !"java/lang/invoke/ConstantBootstraps".equals(bootstrap.getMethod().getDeclaringType().getInternalName())) {
            return null;
        }
        final List<Object> arguments = bootstrap.getArguments();
        if (arguments.isEmpty() || !(arguments.get(0) instanceof MethodHandle)) {
            return null;
        }
        final MethodReference factory = ((MethodHandle) arguments.get(0)).getMethod();
        if (!"of".equals(factory.getName()) || !owner.equals(factory.getDeclaringType().getInternalName()) ||
            arguments.size() != factory.getParameters().size() + 1) {
            return null;
        }
        return arguments.subList(1, arguments.size());
    }
}
