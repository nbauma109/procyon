package com.strobel.decompiler.ast;

import com.strobel.assembler.metadata.*;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

public class LambdaParameterInferenceTests {
    private static final MetadataParser PARSER = new MetadataParser();
    private static final MethodDefinition APPLY = PARSER.parseMethod(
        PARSER.parseTypeDescriptor("java/util/function/Function"), "apply", "(Ljava/lang/Object;)Ljava/lang/Object;").resolve();
    private static final MethodHandle HANDLE = new MethodHandle(APPLY, MethodHandleType.InvokeInterface);

    private static Map<TypeReference, TypeReference> infer(final DynamicCallSite callSite) {
        final Map<TypeReference, TypeReference> mappings = new HashMap<>();
        TypeAnalysis.inferLambdaParameterMappings(callSite, APPLY, mappings);
        return mappings;
    }

    private static DynamicCallSite site(final Object... arguments) {
        return new DynamicCallSite(0, HANDLE, Arrays.asList(arguments), "apply",
                                   PARSER.parseMethodSignature("()Ljava/util/function/Function;"));
    }

    @Test
    public void ignoresMissingOrIncompatibleInstantiatedDescriptors() {
        assertTrue(infer(null).isEmpty());
        assertTrue(infer(site(APPLY, HANDLE)).isEmpty());
        assertTrue(infer(site(APPLY, HANDLE, "not a method type")).isEmpty());
        assertTrue(infer(site(APPLY, HANDLE, PARSER.parseMethodSignature("()Ljava/lang/Object;"))).isEmpty());
    }

    @Test
    public void infersConcreteParametersButNotErasedGenericTypes() {
        final IMethodSignature concrete = PARSER.parseMethodSignature("(Ljava/lang/String;)Ljava/lang/Integer;");
        final Map<TypeReference, TypeReference> mappings = infer(site(APPLY, HANDLE, concrete));
        assertEquals(1, mappings.size());
        assertTrue(MetadataHelper.isSameType(CommonTypeReferences.String, mappings.get(APPLY.getParameters().get(0).getParameterType())));

        for (final String descriptor : Arrays.asList("(Ljava/lang/Object;)Ljava/lang/Object;",
                                                     "(Ljava/util/List;)Ljava/lang/Object;")) {
            assertTrue(infer(site(APPLY, HANDLE, PARSER.parseMethodSignature(descriptor))).isEmpty());
        }

        final TypeDefinition generic = MetadataSystem.instance().lookupType("java/util/List").resolve();
        final IMethodSignature genericDescriptor = CoreMetadataFactory.make(MetadataSystem.instance(), APPLY).makeMethodSignature(
            BuiltinTypes.Object, Collections.singletonList(generic), Collections.emptyList(), Collections.emptyList());
        assertTrue(infer(site(APPLY, HANDLE, genericDescriptor)).isEmpty());
    }
}
