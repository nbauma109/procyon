package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.metadata.BuiltinTypes;
import com.strobel.assembler.metadata.GenericParameter;
import com.strobel.assembler.metadata.MetadataSystem;
import com.strobel.assembler.metadata.MethodDefinition;
import com.strobel.assembler.metadata.MethodReference;
import com.strobel.assembler.metadata.ParameterDefinition;
import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.assembler.metadata.WildcardType;
import com.strobel.decompiler.DecompilerContext;
import org.junit.Test;

import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class LambdaToAnonymousClassTransformTests {
    private static MethodDefinition findMethod(final TypeDefinition type, final String name, final int paramCount) {
        for (final MethodDefinition m : type.getDeclaredMethods()) {
            if (name.equals(m.getName()) && m.getParameters().size() == paramCount) {
                return m;
            }
        }
        throw new AssertionError("Method not found: " + name);
    }

    @Test
    public void checksGenericScopeAndWildcards() {
        final MetadataSystem metadata = MetadataSystem.instance();
        final TypeDefinition listDef = metadata.lookupType("java/util/List").resolve();
        final TypeDefinition mapEntryDef = metadata.lookupType("java/util/Map$Entry").resolve();
        final TypeDefinition mapDef = metadata.lookupType("java/util/Map").resolve();
        final TypeDefinition collectionsDef = metadata.lookupType("java/util/Collections").resolve();

        final MethodDefinition currentMethod = findMethod(collectionsDef, "emptyList", 0);
        final MethodDefinition otherMethod = findMethod(collectionsDef, "emptyMap", 0);
        final MethodDefinition instanceMethod = findMethod(mapEntryDef, "getKey", 0);
        final MethodDefinition staticEntryMethod = findMethod(mapEntryDef, "comparingByKey", 0);

        final DecompilerContext context = new DecompilerContext();
        context.setCurrentType(mapEntryDef);
        context.setCurrentMethod(currentMethod);

        final LambdaToAnonymousClassTransform transform = new LambdaToAnonymousClassTransform(context);

        assertTrue(transform.isTypeInScope(listDef.makeGenericType(BuiltinTypes.Object)));
        assertFalse(transform.isTypeInScope(WildcardType.makeSuper(BuiltinTypes.Object)));
        assertFalse(transform.isTypeInScope(listDef.makeGenericType(WildcardType.makeExtends(BuiltinTypes.Object))));

        final GenericParameter methodParam = currentMethod.getGenericParameters().get(0);
        final GenericParameter otherMethodParam = otherMethod.getGenericParameters().get(0);
        final GenericParameter sameTypeParam = mapEntryDef.getGenericParameters().get(0);
        final GenericParameter outerTypeParam = mapDef.getGenericParameters().get(0);
        final GenericParameter orphanParam = new GenericParameter("X");

        assertTrue(transform.isTypeInScope(methodParam));
        assertFalse(transform.isGenericParameterInScope(otherMethodParam));
        assertFalse(transform.isGenericParameterInScope(sameTypeParam));
        assertFalse(transform.isGenericParameterInScope(orphanParam));

        context.setCurrentMethod(instanceMethod);
        assertTrue(transform.isGenericParameterInScope(sameTypeParam));
        assertFalse(transform.isGenericParameterInScope(outerTypeParam));

        final TypeDefinition hashMapDef = metadata.lookupType("java/util/HashMap").resolve();
        final TypeDefinition keySetDef = metadata.lookupType("java/util/HashMap$KeySet").resolve();
        context.setCurrentType(keySetDef);
        context.setCurrentMethod(findMethod(keySetDef, "iterator", 0));
        assertTrue(transform.isGenericParameterInScope(hashMapDef.getGenericParameters().get(0)));

        context.setCurrentType(mapEntryDef);

        context.setCurrentMethod(staticEntryMethod);
        assertFalse(transform.isGenericParameterInScope(outerTypeParam));
        assertFalse(transform.isGenericParameterInScope(methodParam));

        context.setCurrentMethod(null);
        assertFalse(transform.isGenericParameterInScope(methodParam));
        assertFalse(transform.isGenericParameterInScope(outerTypeParam));
    }

    @Test
    public void resolvesParameterTypeSafely() {
        final MetadataSystem metadata = MetadataSystem.instance();
        final TypeDefinition listDef = metadata.lookupType("java/util/List").resolve();
        final MethodDefinition addOne = findMethod(listDef, "add", 1);

        assertNotNull(LambdaToAnonymousClassTransform.resolvedParameterType(addOne, 0));
        assertNull(LambdaToAnonymousClassTransform.resolvedParameterType(addOne, 5));

        final MethodReference unresolved = new MethodReference() {
            @Override
            public String getName() {
                return "missing";
            }

            @Override
            public TypeReference getReturnType() {
                return BuiltinTypes.Void;
            }

            @Override
            public MethodDefinition resolve() {
                return null;
            }

            @Override
            public List<ParameterDefinition> getParameters() {
                return Collections.emptyList();
            }

            @Override
            public TypeReference getDeclaringType() {
                return listDef;
            }
        };
        assertNull(LambdaToAnonymousClassTransform.resolvedParameterType(unresolved, 0));
    }

    @Test
    public void detectsConstrainedReturnParameters() {
        final MetadataSystem metadata = MetadataSystem.instance();
        final TypeDefinition listDef = metadata.lookupType("java/util/List").resolve();
        final TypeDefinition collectionsDef = metadata.lookupType("java/util/Collections").resolve();
        final MethodDefinition emptyList = findMethod(collectionsDef, "emptyList", 0);
        final GenericParameter listParam = emptyList.getGenericParameters().get(0);

        assertFalse(LambdaToAnonymousClassTransform.containsGenericParameter(null, listParam));
        assertTrue(LambdaToAnonymousClassTransform.containsGenericParameter(listParam, listParam));
        assertTrue(LambdaToAnonymousClassTransform.containsGenericParameter(WildcardType.makeExtends(listParam), listParam));
        assertTrue(LambdaToAnonymousClassTransform.containsGenericParameter(WildcardType.makeSuper(listParam), listParam));
        assertTrue(LambdaToAnonymousClassTransform.containsGenericParameter(listParam.makeArrayType(), listParam));
        assertTrue(LambdaToAnonymousClassTransform.containsGenericParameter(listDef.makeGenericType(listParam), listParam));
        final TypeReference stringType = metadata.lookupType("java/lang/String");
        assertFalse(LambdaToAnonymousClassTransform.containsGenericParameter(stringType, listParam));

        final LambdaToAnonymousClassTransform transform = new LambdaToAnonymousClassTransform(new DecompilerContext());
        final GenericParameter classParam = listDef.getGenericParameters().get(0);
        assertTrue(transform.isReturnParamConstrained(null, emptyList, 0, classParam));
        assertTrue(transform.isReturnParamConstrained(null, emptyList, 0, listParam));

        final MethodDefinition maxMethod = findMethod(collectionsDef, "max", 1);
        final GenericParameter boundedParam = maxMethod.getGenericParameters().get(0);
        assertTrue(transform.isReturnParamConstrained(null, emptyList, 0, boundedParam));

        final MethodDefinition swapMethod = findMethod(collectionsDef, "swap", 3);
        assertFalse(transform.isReturnParamConstrained(null, swapMethod, 0, listParam));
    }

    @Test
    public void selectsGenericParameterRespectingSpecialization() {
        final MetadataSystem metadata = MetadataSystem.instance();
        final TypeDefinition listDef = metadata.lookupType("java/util/List").resolve();
        final MethodDefinition addOne = findMethod(listDef, "add", 1);
        final GenericParameter listParam = listDef.getGenericParameters().get(0);
        final TypeReference stringType = metadata.lookupType("java/lang/String");
        final MethodReference specializedAdd = com.strobel.assembler.metadata.MetadataHelper.asMemberOf(
            addOne,
            listDef.makeGenericType(stringType)
        );

        assertNotNull(LambdaToAnonymousClassTransform.genericParameterOf(addOne, listParam, listParam));
        assertNotNull(LambdaToAnonymousClassTransform.genericParameterOf(addOne, BuiltinTypes.Object, listParam));
        assertNull(LambdaToAnonymousClassTransform.genericParameterOf(specializedAdd, stringType, listParam));
        assertNull(LambdaToAnonymousClassTransform.genericParameterOf(addOne, BuiltinTypes.Object, BuiltinTypes.Object));

        final TypeDefinition streamDef = metadata.lookupType("java/util/stream/Stream").resolve();
        MethodDefinition streamOf = null;
        for (final MethodDefinition m : streamDef.getDeclaredMethods()) {
            if ("of".equals(m.getName()) && m.getParameters().size() == 1 && m.getParameters().get(0).getParameterType().isArray()) {
                streamOf = m;
                break;
            }
        }
        assertNotNull(streamOf);
        final MethodDefinition resolvedOf = streamOf;
        final TypeReference methodType = metadata.lookupType("java/lang/reflect/Method");
        final MethodReference specializedOf = new MethodReference() {
            @Override
            public String getName() { return "of"; }
            @Override
            public TypeReference getReturnType() { return resolvedOf.getReturnType(); }
            @Override
            public MethodDefinition resolve() { return resolvedOf; }
            @Override
            public List<ParameterDefinition> getParameters() {
                return Collections.singletonList(new ParameterDefinition(0, "values", methodType.makeArrayType()));
            }
            @Override
            public TypeReference getDeclaringType() { return streamDef; }
        };
        final TypeReference subRet = LambdaToAnonymousClassTransform.substituteMethodGroupReturn(
            specializedOf,
            resolvedOf,
            specializedOf
        );
        org.junit.Assert.assertEquals(
            "java.util.stream.Stream<java.lang.reflect.Method>",
            subRet.getFullName() + "<" + ((com.strobel.assembler.metadata.IGenericInstance) subRet)
                .getTypeArguments().get(0).getFullName() + ">"
        );

        final MethodDefinition streamEmpty = streamDef.getDeclaredMethods().stream()
            .filter(m -> "empty".equals(m.getName()) && m.getParameters().isEmpty())
            .findFirst()
            .orElse(null);
        assertNotNull(streamEmpty);
        org.junit.Assert.assertSame(
            streamEmpty.getReturnType(),
            LambdaToAnonymousClassTransform.substituteMethodGroupReturn(streamEmpty, streamEmpty, streamEmpty)
        );

        final MethodDefinition streamCount = streamDef.getDeclaredMethods().stream()
            .filter(m -> "count".equals(m.getName()) && m.getParameters().isEmpty())
            .findFirst()
            .orElse(null);
        assertNotNull(streamCount);
        org.junit.Assert.assertSame(
            streamCount.getReturnType(),
            LambdaToAnonymousClassTransform.substituteMethodGroupReturn(streamCount, streamCount, streamCount)
        );

        final TypeDefinition fnDef = metadata.lookupType("java/util/function/Function").resolve();
        final MethodDefinition applyDef = fnDef.getDeclaredMethods().stream()
            .filter(m -> "apply".equals(m.getName()) && m.getParameters().size() == 1)
            .findFirst()
            .orElse(null);
        assertNotNull(applyDef);
        final MethodReference specializedApply = new MethodReference() {
            @Override
            public String getName() { return "apply"; }
            @Override
            public TypeReference getReturnType() { return methodType; }
            @Override
            public MethodDefinition resolve() { return applyDef; }
            @Override
            public List<ParameterDefinition> getParameters() {
                return Collections.singletonList(new ParameterDefinition(0, "t", stringType));
            }
            @Override
            public TypeReference getDeclaringType() { return fnDef; }
        };
        final List<TypeReference> fnTypeArgs = new java.util.ArrayList<>(
            java.util.Arrays.asList(BuiltinTypes.Object, methodType)
        );
        org.junit.Assert.assertTrue(
            LambdaToAnonymousClassTransform.refineRawObjectParameters(
                fnTypeArgs,
                fnDef.getGenericParameters(),
                applyDef,
                specializedApply
            )
        );
        org.junit.Assert.assertEquals("java.lang.String", fnTypeArgs.get(0).getFullName());
        org.junit.Assert.assertFalse(
            LambdaToAnonymousClassTransform.refineRawObjectParameters(
                fnTypeArgs,
                fnDef.getGenericParameters(),
                applyDef,
                applyDef
            )
        );
    }

    @Test
    public void coversRefinementPredicatesAndHelpers() {
        final MetadataSystem metadata = MetadataSystem.instance();
        final TypeDefinition listDef = metadata.lookupType("java/util/List").resolve();
        final TypeReference stringType = metadata.lookupType("java/lang/String");
        final TypeReference wildList = listDef.makeGenericType(WildcardType.unbounded());
        final TypeReference stringList = listDef.makeGenericType(stringType);

        assertFalse(LambdaToAnonymousClassTransform.hasAnyWildcardTypeArg(Collections.singletonList(stringList)));
        assertTrue(LambdaToAnonymousClassTransform.hasAnyWildcardTypeArg(Collections.singletonList(wildList)));

        assertFalse(LambdaToAnonymousClassTransform.isRefinableType(null));
        assertFalse(LambdaToAnonymousClassTransform.isRefinableType(BuiltinTypes.Void));
        assertFalse(LambdaToAnonymousClassTransform.isRefinableType(BuiltinTypes.Integer));
        assertFalse(LambdaToAnonymousClassTransform.isRefinableType(WildcardType.unbounded()));
        assertFalse(LambdaToAnonymousClassTransform.isRefinableType(BuiltinTypes.Null));
        assertFalse(LambdaToAnonymousClassTransform.isRefinableType(BuiltinTypes.Object));
        assertTrue(LambdaToAnonymousClassTransform.isRefinableType(stringType));

        final com.strobel.decompiler.languages.java.ast.IdentifierExpression arg0 =
            new com.strobel.decompiler.languages.java.ast.IdentifierExpression(0, "a");
        final com.strobel.decompiler.languages.java.ast.IdentifierExpression arg1 =
            new com.strobel.decompiler.languages.java.ast.IdentifierExpression(0, "b");
        final com.strobel.decompiler.languages.java.ast.IdentifierExpression missing =
            new com.strobel.decompiler.languages.java.ast.IdentifierExpression(0, "c");
        final com.strobel.decompiler.languages.java.ast.InvocationExpression invocation =
            new com.strobel.decompiler.languages.java.ast.InvocationExpression(
                0,
                new com.strobel.decompiler.languages.java.ast.IdentifierExpression(0, "m"),
                arg0,
                arg1
            );
        org.junit.Assert.assertEquals(0, LambdaToAnonymousClassTransform.argumentIndex(invocation, arg0));
        org.junit.Assert.assertEquals(1, LambdaToAnonymousClassTransform.argumentIndex(invocation, arg1));
        org.junit.Assert.assertEquals(-1, LambdaToAnonymousClassTransform.argumentIndex(invocation, missing));

        final DecompilerContext context = new DecompilerContext();
        final LambdaToAnonymousClassTransform transform = new LambdaToAnonymousClassTransform(context);
        assertFalse(transform.isObjectReturningLambda(arg0));

        final com.strobel.decompiler.languages.java.ast.LambdaExpression emptyBlockLambda =
            new com.strobel.decompiler.languages.java.ast.LambdaExpression(0);
        emptyBlockLambda.setBody(new com.strobel.decompiler.languages.java.ast.BlockStatement());
        assertFalse(transform.isObjectReturningLambda(emptyBlockLambda));

        final com.strobel.decompiler.languages.java.ast.SimpleType objType =
            new com.strobel.decompiler.languages.java.ast.SimpleType("Object");
        objType.putUserData(com.strobel.decompiler.languages.java.ast.Keys.TYPE_REFERENCE, BuiltinTypes.Object);
        final com.strobel.decompiler.languages.java.ast.CastExpression castObj =
            new com.strobel.decompiler.languages.java.ast.CastExpression(
                objType,
                new com.strobel.decompiler.languages.java.ast.PrimitiveExpression(0, "s")
            );
        final com.strobel.decompiler.languages.java.ast.LambdaExpression objLambda =
            new com.strobel.decompiler.languages.java.ast.LambdaExpression(0);
        objLambda.setBody(castObj);
        assertTrue(transform.isObjectReturningLambda(objLambda));

        final com.strobel.decompiler.languages.java.ast.LambdaExpression strLambda =
            new com.strobel.decompiler.languages.java.ast.LambdaExpression(0);
        strLambda.setBody(new com.strobel.decompiler.languages.java.ast.PrimitiveExpression(0, "s"));
        assertFalse(transform.isObjectReturningLambda(strLambda));

        final TypeDefinition fnDef = metadata.lookupType("java/util/function/Function").resolve();
        final GenericParameter gpT = fnDef.getGenericParameters().get(0);
        final GenericParameter gpR = fnDef.getGenericParameters().get(1);
        assertTrue(LambdaToAnonymousClassTransform.containsTypeArg(WildcardType.makeSuper(gpT), gpT));
        assertFalse(LambdaToAnonymousClassTransform.containsTypeArg(WildcardType.makeSuper(gpT), gpR));
        assertFalse(LambdaToAnonymousClassTransform.sharesReturnGenericParam(stringType, stringList));
        assertFalse(LambdaToAnonymousClassTransform.sharesReturnGenericParam(stringList, stringType));
        assertTrue(LambdaToAnonymousClassTransform.sharesReturnGenericParam(listDef.makeGenericType(gpT), listDef.makeGenericType(gpT)));
        assertFalse(LambdaToAnonymousClassTransform.sharesReturnGenericParam(listDef.makeGenericType(gpR), listDef.makeGenericType(gpT)));
    }

    @Test
    public void verifiesCollectLinkageAndContextualTypes() {
        final MetadataSystem metadata = MetadataSystem.instance();
        final TypeDefinition fnDef = metadata.lookupType("java/util/function/Function").resolve();
        final GenericParameter gpT = fnDef.getGenericParameters().get(0);
        final TypeDefinition streamDef = metadata.lookupType("java/util/stream/Stream").resolve();
        final TypeDefinition collectorsDef = metadata.lookupType("java/util/stream/Collectors").resolve();
        final MethodDefinition collectMethod = findMethod(streamDef, "collect", 1);
        final MethodDefinition collectingAndThen = findMethod(collectorsDef, "collectingAndThen", 2);
        final MethodDefinition streamEmpty = findMethod(streamDef, "empty", 0);

        final com.strobel.decompiler.languages.java.ast.IdentifierExpression innerArg =
            new com.strobel.decompiler.languages.java.ast.IdentifierExpression(0, "x");
        final com.strobel.decompiler.languages.java.ast.InvocationExpression innerInv =
            new com.strobel.decompiler.languages.java.ast.InvocationExpression(
                0,
                new com.strobel.decompiler.languages.java.ast.IdentifierExpression(0, "inner"),
                innerArg
            );
        final com.strobel.decompiler.languages.java.ast.InvocationExpression outerInv =
            new com.strobel.decompiler.languages.java.ast.InvocationExpression(
                0,
                new com.strobel.decompiler.languages.java.ast.IdentifierExpression(0, "outer"),
                innerInv
            );
        assertFalse(LambdaToAnonymousClassTransform.linksCollectReturnType(outerInv, innerInv, innerArg, 1));
        outerInv.putUserData(com.strobel.decompiler.languages.java.ast.Keys.MEMBER_REFERENCE, streamEmpty);
        assertFalse(LambdaToAnonymousClassTransform.linksCollectReturnType(outerInv, innerInv, innerArg, 1));
        outerInv.putUserData(com.strobel.decompiler.languages.java.ast.Keys.MEMBER_REFERENCE, collectMethod);
        innerInv.putUserData(com.strobel.decompiler.languages.java.ast.Keys.MEMBER_REFERENCE, collectingAndThen);
        assertFalse(LambdaToAnonymousClassTransform.linksCollectReturnType(outerInv, innerInv, innerArg, 1));
        final com.strobel.decompiler.languages.java.ast.IdentifierExpression finisherArg =
            new com.strobel.decompiler.languages.java.ast.IdentifierExpression(0, "finisher");
        innerInv.getArguments().add(finisherArg);
        assertTrue(LambdaToAnonymousClassTransform.linksCollectReturnType(outerInv, innerInv, finisherArg, 1));
        assertFalse(LambdaToAnonymousClassTransform.linksCollectReturnType(outerInv, innerInv, finisherArg, 0));
        assertFalse(LambdaToAnonymousClassTransform.linksCollectReturnType(outerInv, innerInv, finisherArg, -1));

        final com.strobel.decompiler.languages.java.ast.IdentifierExpression missing =
            new com.strobel.decompiler.languages.java.ast.IdentifierExpression(0, "c");
        assertNull(LambdaToAnonymousClassTransform.invocationArgumentType(missing));
        final com.strobel.decompiler.languages.java.ast.IdentifierExpression ctorArg =
            new com.strobel.decompiler.languages.java.ast.IdentifierExpression(0, "fn");
        final com.strobel.decompiler.languages.java.ast.ObjectCreationExpression ctor =
            new com.strobel.decompiler.languages.java.ast.ObjectCreationExpression(
                0,
                com.strobel.decompiler.languages.java.ast.AstType.NULL,
                ctorArg
            );
        assertNull(LambdaToAnonymousClassTransform.invocationArgumentType(ctorArg));
        final MethodDefinition applyDef = findMethod(fnDef, "apply", 1);
        ctor.putUserData(com.strobel.decompiler.languages.java.ast.Keys.MEMBER_REFERENCE, applyDef);
        assertNotNull(LambdaToAnonymousClassTransform.invocationArgumentType(ctorArg));

        final DecompilerContext context = new DecompilerContext();
        final LambdaToAnonymousClassTransform transform = new LambdaToAnonymousClassTransform(context);
        final com.strobel.decompiler.languages.java.ast.SimpleType objType =
            new com.strobel.decompiler.languages.java.ast.SimpleType("Object");
        objType.putUserData(com.strobel.decompiler.languages.java.ast.Keys.TYPE_REFERENCE, BuiltinTypes.Object);
        final com.strobel.decompiler.languages.java.ast.CastExpression castParent =
            new com.strobel.decompiler.languages.java.ast.CastExpression(objType, missing);
        assertNotNull(transform.expectedFunctionalType(missing));
        castParent.remove();

        assertTrue(LambdaToAnonymousClassTransform.containsTypeArg(WildcardType.makeExtends(gpT), gpT));
        assertFalse(LambdaToAnonymousClassTransform.containsTypeArg(WildcardType.unbounded(), gpT));
        assertTrue(LambdaToAnonymousClassTransform.isContextualReturnFixed(WildcardType.makeSuper(BuiltinTypes.Object)));
        assertFalse(LambdaToAnonymousClassTransform.isContextualReturnFixed(WildcardType.makeExtends(BuiltinTypes.Object)));

        final com.strobel.decompiler.languages.java.ast.InvocationExpression unrelatedOuter =
            new com.strobel.decompiler.languages.java.ast.InvocationExpression(
                0,
                new com.strobel.decompiler.languages.java.ast.IdentifierExpression(0, "unrelated")
            );
        unrelatedOuter.putUserData(com.strobel.decompiler.languages.java.ast.Keys.MEMBER_REFERENCE, collectMethod);
        assertFalse(LambdaToAnonymousClassTransform.linksCollectReturnType(unrelatedOuter, innerInv, finisherArg, 1));

        final com.strobel.decompiler.languages.java.ast.IdentifierExpression rightNode =
            new com.strobel.decompiler.languages.java.ast.IdentifierExpression(0, "rhs");
        final com.strobel.decompiler.languages.java.ast.AssignmentExpression assign =
            new com.strobel.decompiler.languages.java.ast.AssignmentExpression(
                new com.strobel.decompiler.languages.java.ast.IdentifierExpression(0, "lhs"),
                rightNode
            );
        assertNull(transform.expectedFunctionalType(rightNode));
        assign.remove();
    }

    @Test
    public void coversContextualTypesAndEdgeCases() {
        final MetadataSystem metadata = MetadataSystem.instance();
        final TypeDefinition listDef = metadata.lookupType("java/util/List").resolve();
        final TypeDefinition fnDef = metadata.lookupType("java/util/function/Function").resolve();
        final TypeReference stringType = metadata.lookupType("java/lang/String");
        final TypeReference wildList = listDef.makeGenericType(WildcardType.unbounded());

        assertTrue(LambdaToAnonymousClassTransform.isContextualReturnFixed(wildList));
        assertFalse(LambdaToAnonymousClassTransform.isContextualReturnFixed(WildcardType.makeSuper(stringType)));
        assertFalse(LambdaToAnonymousClassTransform.isContextualReturnFixed(stringType));

        final TypeReference numberType = metadata.lookupType("java/lang/Number");
        final TypeReference integerType = metadata.lookupType("java/lang/Integer");
        assertTrue(LambdaToAnonymousClassTransform.satisfiesLowerBound(null, integerType));
        assertTrue(LambdaToAnonymousClassTransform.satisfiesLowerBound(stringType, integerType));
        assertTrue(LambdaToAnonymousClassTransform.satisfiesLowerBound(WildcardType.makeExtends(numberType), integerType));
        assertTrue(LambdaToAnonymousClassTransform.satisfiesLowerBound(WildcardType.makeSuper(integerType), numberType));
        assertFalse(LambdaToAnonymousClassTransform.satisfiesLowerBound(WildcardType.makeSuper(numberType), integerType));

        final DecompilerContext context = new DecompilerContext();
        final LambdaToAnonymousClassTransform transform = new LambdaToAnonymousClassTransform(context);

        final com.strobel.decompiler.languages.java.ast.SimpleType fnType =
            new com.strobel.decompiler.languages.java.ast.SimpleType("Function");
        fnType.putUserData(com.strobel.decompiler.languages.java.ast.Keys.TYPE_REFERENCE, fnDef);

        final com.strobel.decompiler.languages.java.ast.IdentifierExpression varInitExpr =
            new com.strobel.decompiler.languages.java.ast.IdentifierExpression(0, "v");
        final com.strobel.decompiler.languages.java.ast.VariableDeclarationStatement varDecl =
            new com.strobel.decompiler.languages.java.ast.VariableDeclarationStatement(fnType.clone(), "f", varInitExpr);
        assertNotNull(transform.expectedFunctionalType(varInitExpr));
        varDecl.remove();

        final com.strobel.decompiler.languages.java.ast.IdentifierExpression fieldInitExpr =
            new com.strobel.decompiler.languages.java.ast.IdentifierExpression(0, "fv");
        final com.strobel.decompiler.languages.java.ast.FieldDeclaration fieldDecl =
            new com.strobel.decompiler.languages.java.ast.FieldDeclaration();
        fieldDecl.setReturnType(fnType.clone());
        fieldDecl.getVariables().add(
            new com.strobel.decompiler.languages.java.ast.VariableInitializer("fld", fieldInitExpr)
        );
        assertNotNull(transform.expectedFunctionalType(fieldInitExpr));
        fieldDecl.remove();

        final com.strobel.decompiler.languages.java.ast.IdentifierExpression retExpr =
            new com.strobel.decompiler.languages.java.ast.IdentifierExpression(0, "r");
        final com.strobel.decompiler.languages.java.ast.ReturnStatement retStmt =
            new com.strobel.decompiler.languages.java.ast.ReturnStatement(0, retExpr);
        assertNull(transform.expectedFunctionalType(retExpr));
        final com.strobel.decompiler.languages.java.ast.MethodDeclaration synthMethod =
            new com.strobel.decompiler.languages.java.ast.MethodDeclaration();
        synthMethod.setReturnType(fnType.clone());
        synthMethod.setBody(new com.strobel.decompiler.languages.java.ast.BlockStatement(retStmt));
        assertNotNull(transform.expectedFunctionalType(retExpr));
        synthMethod.remove();

        final com.strobel.decompiler.languages.java.ast.IdentifierExpression lhs =
            new com.strobel.decompiler.languages.java.ast.IdentifierExpression(0, "lhs");
        lhs.putUserData(com.strobel.decompiler.languages.java.ast.Keys.TYPE_REFERENCE, fnDef);
        final com.strobel.decompiler.languages.java.ast.IdentifierExpression rhs =
            new com.strobel.decompiler.languages.java.ast.IdentifierExpression(0, "rhs");
        final com.strobel.decompiler.languages.java.ast.AssignmentExpression assign =
            new com.strobel.decompiler.languages.java.ast.AssignmentExpression(lhs, rhs);
        assertNull(transform.expectedFunctionalType(lhs));
        assertNull(transform.expectedFunctionalType(rhs));
        assign.remove();

        final com.strobel.decompiler.languages.java.ast.IdentifierExpression targetExpr =
            new com.strobel.decompiler.languages.java.ast.IdentifierExpression(0, "m");
        final MethodDefinition applyDef = findMethod(fnDef, "apply", 1);
        targetExpr.putUserData(com.strobel.decompiler.languages.java.ast.Keys.MEMBER_REFERENCE, applyDef);
        final com.strobel.decompiler.languages.java.ast.IdentifierExpression arg0 =
            new com.strobel.decompiler.languages.java.ast.IdentifierExpression(0, "a0");
        final com.strobel.decompiler.languages.java.ast.IdentifierExpression arg1 =
            new com.strobel.decompiler.languages.java.ast.IdentifierExpression(0, "a1");
        final com.strobel.decompiler.languages.java.ast.InvocationExpression inv =
            new com.strobel.decompiler.languages.java.ast.InvocationExpression(0, targetExpr, arg0, arg1);
        assertNotNull(LambdaToAnonymousClassTransform.invocationArgumentType(arg0));
        assertNull(LambdaToAnonymousClassTransform.invocationArgumentType(arg1));
        inv.remove();
    }

    @Test
    public void findsSamParameterIndexOfTypeParameter() {
        final TypeDefinition fnDef = MetadataSystem.instance().lookupType("java/util/function/Function").resolve();
        final List<ParameterDefinition> params = findMethod(fnDef, "apply", 1).getParameters();

        assertEquals(0, LambdaToAnonymousClassTransform.samParamIndexForTypeParam(params, fnDef.getGenericParameters().get(0)));
        assertEquals(-1, LambdaToAnonymousClassTransform.samParamIndexForTypeParam(params, fnDef.getGenericParameters().get(1)));
    }

    @Test
    public void infersLambdaReturnTypeOnlyFromExpressionBodies() {
        final LambdaToAnonymousClassTransform transform = new LambdaToAnonymousClassTransform(new DecompilerContext());

        assertNull(transform.lambdaReturnType(new com.strobel.decompiler.languages.java.ast.PrimitiveExpression(1)));

        final com.strobel.decompiler.languages.java.ast.LambdaExpression empty =
            new com.strobel.decompiler.languages.java.ast.LambdaExpression(0);
        empty.setBody(new com.strobel.decompiler.languages.java.ast.BlockStatement());
        assertNull(transform.lambdaReturnType(empty));

        final com.strobel.decompiler.languages.java.ast.LambdaExpression single =
            new com.strobel.decompiler.languages.java.ast.LambdaExpression(0);
        single.setBody(new com.strobel.decompiler.languages.java.ast.BlockStatement(
            new com.strobel.decompiler.languages.java.ast.ReturnStatement(
                new com.strobel.decompiler.languages.java.ast.PrimitiveExpression("s"))));
        transform.lambdaReturnType(single);
    }
}
