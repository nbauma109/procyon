package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.ir.attributes.BootstrapMethodsTableEntry;
import com.strobel.assembler.metadata.*;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.ast.Variable;
import com.strobel.decompiler.languages.java.ast.*;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

public class TypeSwitchLabelsTests {
    private static final MetadataParser PARSER = new MetadataParser();
    private static final TypeReference STRING = PARSER.parseTypeDescriptor("java/lang/String");

    private static TypeReference type(final String name) {
        return MetadataSystem.instance().lookupType(name);
    }

    private static DecompilerContext context(final boolean withBuilder) {
        final DecompilerContext context = new DecompilerContext();
        context.setCurrentType(STRING.resolve());
        if (withBuilder) {
            context.putUserData(Keys.AST_BUILDER, new AstBuilder(context));
        }
        return context;
    }

    private static IdentifierExpression selector(final TypeReference selectorType) {
        final IdentifierExpression selector = new IdentifierExpression("value");
        if (selectorType != null) {
            final Variable variable = new Variable();
            variable.setName("value");
            variable.setType(selectorType);
            selector.putUserData(Keys.VARIABLE, variable);
        }
        return selector;
    }

    private static InvocationExpression call(final String owner, final String name, final Expression selector, final List<Object> labels) {
        final MethodReference bootstrap = PARSER.parseMethod(PARSER.parseTypeDescriptor(owner), name, "()V");
        final InvocationExpression call = new InvocationExpression(new IdentifierExpression(name), selector, new PrimitiveExpression(0));
        call.putUserData(Keys.DYNAMIC_CALL_SITE, new DynamicCallSite(0, new MethodHandle(bootstrap, MethodHandleType.InvokeStatic),
                         labels, name, PARSER.parseMethodSignature("(Ljava/lang/annotation/RetentionPolicy;I)I")));
        return call;
    }

    private static TypeSwitchLabels labels(final TypeReference selectorType, final Object... labels) {
        return TypeSwitchLabels.of(context(true), call("java/lang/runtime/SwitchBootstraps", "typeSwitch",
                                                       selector(selectorType), Arrays.asList(labels)));
    }

    private static DynamicConstant condy(final String owner, final String name, final Object... arguments) {
        final DynamicConstant constant = new DynamicConstant(0, "invoke", STRING);
        final MethodReference method = PARSER.parseMethod(PARSER.parseTypeDescriptor(owner), name, "()V");
        constant.link(new BootstrapMethodsTableEntry(new MethodHandle(method, MethodHandleType.InvokeStatic), arguments));
        return constant;
    }

    private static MethodHandle factory(final String owner, final String name, final String signature) {
        return new MethodHandle(PARSER.parseMethod(PARSER.parseTypeDescriptor(owner), name, signature), MethodHandleType.InvokeStatic);
    }

    private static final MethodHandle CLASS_DESC =
        factory("java/lang/constant/ClassDesc", "of", "(Ljava/lang/String;)Ljava/lang/constant/ClassDesc;");
    private static final MethodHandle ENUM_DESC =
        factory("java/lang/Enum$EnumDesc", "of", "(Ljava/lang/constant/ClassDesc;Ljava/lang/String;)Ljava/lang/Enum$EnumDesc;");

    private static DynamicConstant invoke(final Object... arguments) {
        return condy("java/lang/invoke/ConstantBootstraps", "invoke", arguments);
    }

    private static DynamicConstant owner(final Object name) {
        return invoke(CLASS_DESC, name);
    }

    private static DynamicConstant constant(final Object owner, final Object name) {
        return invoke(ENUM_DESC, owner, name);
    }

    @Test
    public void readsEnumConstantsFromTheirDescriptions() {
        final Object good = constant(owner("java.lang.annotation.RetentionPolicy"), "SOURCE");
        final Expression expression = labels(null, good).constant(0);
        assertEquals("SOURCE", ((MemberReferenceExpression) expression).getMemberName());
        assertNull(TypeSwitchLabels.of(context(false), call("java/lang/runtime/SwitchBootstraps", "typeSwitch",
                                                            selector(null), Collections.singletonList(good))).constant(0));
    }

    @Test
    public void declinesDescriptionsOfAnyOtherShape() {
        final Object owner = owner("java.lang.annotation.RetentionPolicy");
        final Object[] descriptions = {
            new DynamicConstant(0, "invoke", STRING),
            condy("java/lang/invoke/ConstantBootstraps", "nullConstant"),
            condy("other/Bootstraps", "invoke", ENUM_DESC, owner, "SOURCE"),
            invoke(),
            invoke("not a handle"),
            invoke(factory("java/lang/Enum$EnumDesc", "other", "(Ljava/lang/String;)V"), "SOURCE"),
            invoke(CLASS_DESC, "SOURCE"),
            invoke(ENUM_DESC, owner),
            constant("not a description", "SOURCE"),
            constant(owner, 1),
            constant(invoke(), "SOURCE"),
            constant(owner(1), "SOURCE"),
            constant(owner("no.such.Type"), "SOURCE"),
            constant(owner, "NO_SUCH_CONSTANT"),
            constant(owner("java.lang.String"), "CASE_INSENSITIVE_ORDER"),
            3.5
        };
        for (int i = 0; i < descriptions.length; ++i) {
            assertNull("description " + i, labels(null, descriptions[i]).constant(0));
        }
    }

    @Test
    public void writesConstantsOnlyForSelectorsWhichAllowThem() {
        assertNotNull(labels(STRING, "a").constant(0));
        assertNull(labels(null, "a").constant(0));
        assertNull(labels(type("java/lang/Object"), "a").constant(0));
        for (final String name : new String[] { "java/lang/Integer", "java/lang/Short", "java/lang/Byte" }) {
            assertEquals(5, ((PrimitiveExpression) labels(type(name), 5).constant(0)).getValue());
        }
        assertEquals('a', ((PrimitiveExpression) labels(type("java/lang/Character"), 97).constant(0)).getValue());
        assertNull(labels(STRING, 5).constant(0));
    }

    @Test
    public void namesStringsAsEnumConstantsForEnumSwitch() {
        final InvocationExpression call = call("java/lang/runtime/SwitchBootstraps", "enumSwitch", selector(null),
                                               Collections.<Object>singletonList("SOURCE"));
        assertNotNull(TypeSwitchLabels.of(context(true), call).constant(0));
    }

    @Test
    public void recognizesOnlySwitchBootstrapsOnAnIdentifier() {
        final List<Object> labels = Collections.<Object>singletonList(STRING);
        final DecompilerContext context = context(true);
        assertNull(TypeSwitchLabels.of(context, new IdentifierExpression("value")));
        assertNull(TypeSwitchLabels.of(context, new InvocationExpression(new IdentifierExpression("plain"))));
        assertNull(TypeSwitchLabels.of(context, call("java/lang/runtime/SwitchBootstraps", "other", selector(null), labels)));
        assertNull(TypeSwitchLabels.of(context, call("other/Bootstraps", "typeSwitch", selector(null), labels)));
        assertNull(TypeSwitchLabels.of(context, call("java/lang/runtime/SwitchBootstraps", "typeSwitch",
                                                     new NullReferenceExpression(), labels)));
        final InvocationExpression extra = call("java/lang/runtime/SwitchBootstraps", "typeSwitch", selector(null), labels);
        extra.getArguments().add(new PrimitiveExpression(1));
        assertNull(TypeSwitchLabels.of(context, extra));
    }

    @Test
    public void decidesWhetherATrailingPatternIsTotal() {
        final List<Statement> none = Collections.emptyList();
        final SimpleType declared = new SimpleType("String");
        declared.putUserData(Keys.TYPE_REFERENCE, STRING);
        final List<Statement> binding = Collections.<Statement>singletonList(
            new VariableDeclarationStatement(declared, "s", new IdentifierExpression("value")));

        assertTrue(labels(STRING, STRING).isTotal(0, none));
        assertTrue(labels(null, STRING).isTotal(0, binding));
        assertFalse(labels(null, STRING).isTotal(0, none));
        assertFalse(labels(type("java/lang/Object"), STRING).isTotal(0, none));
        assertFalse(labels(null, type("java/lang/Integer")).isTotal(0, binding));
        assertFalse(labels(null, "a").isTotal(0, binding));
        assertFalse(labels(null, type("java/lang/Object")).isTotal(0, binding));
        assertFalse(labels(null, BuiltinTypes.Integer).isTotal(0, binding));
    }

    @Test
    public void namesUnreadBindingsWithoutCollisions() {
        final BlockStatement block = new BlockStatement(
            new ExpressionStatement(new IdentifierExpression("ignored")),
            new VariableDeclarationStatement(new SimpleType("String"), "ignored2", new NullReferenceExpression()));
        assertEquals("ignored3", labels(null, STRING).unusedBinding(0, block).getName());
        assertNull(labels(null, "a").unusedBinding(0, block));
        assertNull(TypeSwitchLabels.of(context(false), call("java/lang/runtime/SwitchBootstraps", "typeSwitch", selector(null),
                                                            Collections.<Object>singletonList(STRING))).unusedBinding(0, block));
        assertFalse(TypeSwitchLabels.sameClass(STRING, null));
    }
}
