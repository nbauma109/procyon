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
}
