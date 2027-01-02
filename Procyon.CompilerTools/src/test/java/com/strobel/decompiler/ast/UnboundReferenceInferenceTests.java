package com.strobel.decompiler.ast;

import com.strobel.assembler.metadata.*;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class UnboundReferenceInferenceTests {
    private static final MetadataParser PARSER = new MetadataParser();
    private static final MethodReference LENGTH = PARSER.parseMethod(CommonTypeReferences.String, "length", "()I");
    private static final MethodDefinition APPLY = PARSER.parseMethod(
        PARSER.parseTypeDescriptor("java/util/function/Function"), "apply", "(Ljava/lang/Object;)Ljava/lang/Object;").resolve();

    private static Map<TypeReference, TypeReference> infer(final MethodHandleType kind, final String implementation,
                                                           final Object instantiated) {
        final MethodHandle handle = new MethodHandle(LENGTH, kind);
        final IMethodSignature descriptor = PARSER.parseMethodSignature(implementation);
        final List<Object> bootstrapArguments = Arrays.asList(APPLY, handle, instantiated);
        final DynamicCallSite callSite = new DynamicCallSite(0, handle, bootstrapArguments, "apply", descriptor);
        final Map<TypeReference, TypeReference> mappings = new HashMap<>();
        TypeAnalysis.inferUnboundReferenceParameters(callSite, handle, descriptor.getParameters(), APPLY.getParameters(), mappings);
        return mappings;
    }

    @Test
    public void mapsAConcreteReceiverForInstanceHandlesOnly() {
        final IMethodSignature instantiated = PARSER.parseMethodSignature("(Ljava/lang/String;)Ljava/lang/Integer;");
        for (final MethodHandleType kind : Arrays.asList(MethodHandleType.InvokeVirtual, MethodHandleType.InvokeInterface, MethodHandleType.InvokeSpecial)) {
            final Map<TypeReference, TypeReference> mappings = infer(kind, "()I", instantiated);
            assertEquals(1, mappings.size());
            assertTrue(MetadataHelper.isSameType(CommonTypeReferences.String, mappings.get(APPLY.getParameters().get(0).getParameterType())));
        }
        assertTrue(infer(MethodHandleType.InvokeStatic, "()I", instantiated).isEmpty());
        assertTrue(infer(MethodHandleType.InvokeVirtual, "(I)I", instantiated).isEmpty());
    }

    @Test
    public void leavesErasedGenericTypesAndIncompatibleDescriptorsToContextualInference() {
        assertTrue(infer(MethodHandleType.InvokeInterface, "()I", PARSER.parseMethodSignature("(Ljava/util/Map$Entry;)Ljava/lang/Object;")).isEmpty());
        final TypeDefinition generic = MetadataSystem.instance().lookupType("java/util/Map$Entry").resolve();
        final IMethodSignature resolvedDescriptor = CoreMetadataFactory.make(MetadataSystem.instance(), APPLY).makeMethodSignature(
            BuiltinTypes.Object, Collections.singletonList(generic), Collections.emptyList(), Collections.emptyList());
        assertTrue(infer(MethodHandleType.InvokeInterface, "()I", resolvedDescriptor).isEmpty());
        assertTrue(infer(MethodHandleType.InvokeVirtual, "()I", PARSER.parseMethodSignature("()I")).isEmpty());
        assertTrue(infer(MethodHandleType.InvokeVirtual, "()I", "not a method type").isEmpty());
    }
}
