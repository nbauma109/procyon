package com.strobel.util;

import com.strobel.reflection.MethodInfo;
import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.Types;
import org.junit.Test;

import java.util.List;

import javax.lang.model.type.TypeKind;

import static org.junit.Assert.*;

public class TypeUtilsTests {
    @Test
    public void mapsBoxedTypesToTheirPrimitives() {
        assertSame(PrimitiveTypes.Integer, TypeUtils.getUnderlyingPrimitive(Types.Integer));
        assertSame(PrimitiveTypes.Long, TypeUtils.getUnderlyingPrimitive(Types.Long));
        assertSame(PrimitiveTypes.Boolean, TypeUtils.getUnderlyingPrimitive(Types.Boolean));
        assertSame(PrimitiveTypes.Character, TypeUtils.getUnderlyingPrimitive(Types.Character));
        assertSame(PrimitiveTypes.Double, TypeUtils.getUnderlyingPrimitive(Types.Double));
        assertNull(TypeUtils.getUnderlyingPrimitive(Types.String));
        assertSame(Types.String, TypeUtils.getUnderlyingPrimitiveOrSelf(Types.String));
        assertSame(PrimitiveTypes.Integer, TypeUtils.getUnderlyingPrimitiveOrSelf(Types.Integer));
        assertTrue(TypeUtils.isAutoUnboxed(Types.Integer));
        assertFalse(TypeUtils.isAutoUnboxed(PrimitiveTypes.Integer));
        assertFalse(TypeUtils.isAutoUnboxed(Types.String));
    }

    @Test
    public void mapsPrimitivesToTheirBoxedTypes() {
        assertSame(Types.Integer, TypeUtils.getBoxedType(PrimitiveTypes.Integer));
        assertSame(Types.Short, TypeUtils.getBoxedType(PrimitiveTypes.Short));
        assertSame(Types.Byte, TypeUtils.getBoxedType(PrimitiveTypes.Byte));
        assertSame(Types.Float, TypeUtils.getBoxedType(PrimitiveTypes.Float));
        assertSame(Types.Double, TypeUtils.getBoxedTypeOrSelf(PrimitiveTypes.Double));
        assertSame(Types.String, TypeUtils.getBoxedTypeOrSelf(Types.String));
        assertSame(Types.Integer, TypeUtils.getBoxedTypeOrSelf(Types.Integer));
        assertNull(TypeUtils.getBoxedType(Types.String));
    }

    @Test
    public void classifiesNumericTypes() {
        for (final Type<?> type : new Type<?>[]{
            PrimitiveTypes.Byte, PrimitiveTypes.Short, PrimitiveTypes.Integer, PrimitiveTypes.Long,
            PrimitiveTypes.Float, PrimitiveTypes.Double, Types.Integer, Types.Double}) {

            assertTrue(type.getName(), TypeUtils.isArithmetic(type));
            assertTrue(type.getName(), TypeUtils.isNumeric(type));
        }

        for (final Type<?> type : new Type<?>[]{Types.String, Types.Object, PrimitiveTypes.Boolean, Types.Boolean}) {
            assertFalse(type.getName(), TypeUtils.isArithmetic(type));
        }

        assertTrue(TypeUtils.isIntegral(PrimitiveTypes.Byte));
        assertTrue(TypeUtils.isIntegral(PrimitiveTypes.Short));
        assertTrue(TypeUtils.isIntegral(PrimitiveTypes.Character));
        assertTrue(TypeUtils.isIntegral(PrimitiveTypes.Integer));
        assertTrue(TypeUtils.isIntegral(Types.Long));
        assertFalse(TypeUtils.isIntegral(PrimitiveTypes.Float));
        assertFalse(TypeUtils.isIntegral(PrimitiveTypes.Double));
        assertFalse(TypeUtils.isIntegral(PrimitiveTypes.Boolean));
        assertFalse(TypeUtils.isIntegral(Types.String));
        assertTrue(TypeUtils.isIntegralOrBoolean(PrimitiveTypes.Boolean));
        assertTrue(TypeUtils.isIntegralOrBoolean(Types.Boolean));
        assertTrue(TypeUtils.isIntegralOrBoolean(PrimitiveTypes.Long));
        assertFalse(TypeUtils.isIntegralOrBoolean(PrimitiveTypes.Double));
        assertTrue(TypeUtils.isBoolean(PrimitiveTypes.Boolean));
        assertTrue(TypeUtils.isBoolean(Types.Boolean));
        assertFalse(TypeUtils.isBoolean(PrimitiveTypes.Integer));
    }

    @Test
    public void comparesTypesForEquivalence() {
        assertTrue(TypeUtils.areEquivalent(Types.String, Types.String));
        assertFalse(TypeUtils.areEquivalent(Types.String, Types.Object));
        assertTrue(TypeUtils.areEquivalent(Type.list(Types.String, Types.Integer), Type.list(Types.String, Types.Integer)));
        assertFalse(TypeUtils.areEquivalent(Type.list(Types.String, Types.Integer), Type.list(Types.String)));
        assertFalse(TypeUtils.areEquivalent(Type.list(Types.String, Types.Integer), Type.list(Types.String, Types.Long)));
        assertTrue(TypeUtils.areEquivalentWithOrdering(Type.list(Types.String, Types.Integer), Type.list(Types.String, Types.Integer)));
        assertFalse(TypeUtils.areEquivalentWithOrdering(Type.list(Types.String, Types.Integer), Type.list(Types.Integer, Types.String)));
        assertTrue(TypeUtils.areEquivalent(Type.list(Types.String, Types.Integer), Type.list(Types.Integer, Types.String)));
    }

    @Test
    public void findsIdentityPrimitiveAndBoxingConversions() {
        assertTrue(TypeUtils.hasIdentityPrimitiveOrBoxingConversion(PrimitiveTypes.Integer, PrimitiveTypes.Integer));
        assertTrue(TypeUtils.hasIdentityPrimitiveOrBoxingConversion(PrimitiveTypes.Integer, Types.Integer));
        assertTrue(TypeUtils.hasIdentityPrimitiveOrBoxingConversion(Types.Integer, PrimitiveTypes.Integer));
        assertTrue(TypeUtils.hasIdentityPrimitiveOrBoxingConversion(Types.Integer, Types.Integer));
        assertTrue(TypeUtils.hasIdentityPrimitiveOrBoxingConversion(Types.String, Types.String));
        assertFalse(TypeUtils.hasIdentityPrimitiveOrBoxingConversion(PrimitiveTypes.Integer, PrimitiveTypes.Long));
        assertFalse(TypeUtils.hasIdentityPrimitiveOrBoxingConversion(Types.Integer, Types.Long));
        assertFalse(TypeUtils.hasIdentityPrimitiveOrBoxingConversion(PrimitiveTypes.Integer, Types.Long));
        // Object stands for any type, so it converts to and from everything.
        assertTrue(TypeUtils.hasIdentityPrimitiveOrBoxingConversion(Types.String, Types.Object));
        assertTrue(TypeUtils.hasIdentityPrimitiveOrBoxingConversion(Types.Object, PrimitiveTypes.Integer));
    }

    @Test
    public void findsReferenceConversionsAndAssignability() {
        assertTrue(TypeUtils.hasReferenceConversion(Types.String, Types.Object));
        assertTrue(TypeUtils.hasReferenceConversion(Types.String, Type.of(CharSequence.class)));
        assertTrue(TypeUtils.hasReferenceConversion(Types.Integer, Types.Number));
        assertFalse(TypeUtils.hasReferenceConversion(Types.String, Types.Integer));
        assertFalse(TypeUtils.hasReferenceConversion(PrimitiveTypes.Integer, Types.Object));
        assertTrue(TypeUtils.areReferenceAssignable(Types.Object, Types.String));
        assertTrue(TypeUtils.areReferenceAssignable(Types.Number, Types.Integer));
        assertFalse(TypeUtils.areReferenceAssignable(Types.Integer, Types.Number));
        assertTrue(TypeUtils.areReferenceAssignable(Types.Object, PrimitiveTypes.Integer));
        assertFalse(TypeUtils.areReferenceAssignable(Types.Number, PrimitiveTypes.Integer));
        assertTrue(TypeUtils.isSameOrSubType(Types.Number, Types.Integer));
        assertTrue(TypeUtils.isSameOrSubType(Types.Number, Types.Number));
        assertFalse(TypeUtils.isSameOrSubType(Types.Integer, Types.Number));
    }

    @Test
    public void findsBuiltInEqualityOperators() {
        assertTrue(TypeUtils.hasReferenceEquality(Types.String, Types.Object));
        assertTrue(TypeUtils.hasReferenceEquality(Types.Object, Types.String));
        assertFalse(TypeUtils.hasReferenceEquality(Types.String, Types.Integer));
        assertFalse(TypeUtils.hasReferenceEquality(PrimitiveTypes.Integer, PrimitiveTypes.Integer));
        assertTrue(TypeUtils.hasBuiltInEqualityOperator(PrimitiveTypes.Integer, PrimitiveTypes.Integer));
        assertTrue(TypeUtils.hasBuiltInEqualityOperator(PrimitiveTypes.Boolean, PrimitiveTypes.Boolean));
        assertTrue(TypeUtils.hasBuiltInEqualityOperator(Type.of(Thread.State.class), Type.of(Thread.State.class)));
        assertFalse(TypeUtils.hasBuiltInEqualityOperator(Types.String, Types.Object));
        assertFalse(TypeUtils.hasBuiltInEqualityOperator(Types.String, Types.Integer));
    }

    @Test
    public void findsImplicitNumericConversions() {
        assertTrue(TypeUtils.isImplicitNumericConversion(PrimitiveTypes.Byte, PrimitiveTypes.Integer));
        assertTrue(TypeUtils.isImplicitNumericConversion(PrimitiveTypes.Short, PrimitiveTypes.Long));
        assertTrue(TypeUtils.isImplicitNumericConversion(PrimitiveTypes.Integer, PrimitiveTypes.Double));
        assertTrue(TypeUtils.isImplicitNumericConversion(PrimitiveTypes.Long, PrimitiveTypes.Float));
        assertTrue(TypeUtils.isImplicitNumericConversion(PrimitiveTypes.Float, PrimitiveTypes.Double));
        assertTrue(TypeUtils.isImplicitNumericConversion(PrimitiveTypes.Character, PrimitiveTypes.Integer));
        assertTrue(TypeUtils.isImplicitNumericConversion(Types.Integer, PrimitiveTypes.Long));
        assertFalse(TypeUtils.isImplicitNumericConversion(PrimitiveTypes.Long, PrimitiveTypes.Integer));
        assertFalse(TypeUtils.isImplicitNumericConversion(PrimitiveTypes.Double, PrimitiveTypes.Float));
        assertFalse(TypeUtils.isImplicitNumericConversion(PrimitiveTypes.Integer, PrimitiveTypes.Short));
        assertFalse(TypeUtils.isImplicitNumericConversion(PrimitiveTypes.Boolean, PrimitiveTypes.Integer));
    }

    @Test
    public void findsBoxingAndUnboxingMethods() {
        final MethodInfo box = TypeUtils.getBoxMethod(PrimitiveTypes.Integer);
        final MethodInfo unbox = TypeUtils.getUnboxMethod(Types.Integer);

        assertNotNull(box);
        assertEquals("valueOf", box.getName());
        assertSame(Types.Integer, box.getReturnType());
        assertNotNull(unbox);
        assertEquals("intValue", unbox.getName());
        assertSame(PrimitiveTypes.Integer, unbox.getReturnType());
        assertNotNull(TypeUtils.getBoxMethod(Types.Long));
        assertEquals("longValue", TypeUtils.getUnboxMethod(Types.Long).getName());
        assertEquals("doubleValue", TypeUtils.getUnboxMethod(Types.Double).getName());
        assertEquals("booleanValue", TypeUtils.getUnboxMethod(Types.Boolean).getName());
        assertEquals("charValue", TypeUtils.getUnboxMethod(Types.Character).getName());
        assertNull(TypeUtils.getBoxMethod(Types.String));
        assertNull(TypeUtils.getUnboxMethod(Types.String));

        final MethodInfo widening = TypeUtils.getUnboxMethod(Types.Integer, PrimitiveTypes.Long);

        assertNotNull(widening);
        assertSame(PrimitiveTypes.Long, widening.getReturnType());
    }

    @Test
    public void validatesInvocationTargets() {
        final MethodInfo length = Types.String.getMethod("length");

        assertTrue(TypeUtils.isValidInvocationTargetType(length, Types.String));
        assertFalse(TypeUtils.isValidInvocationTargetType(length, Types.Integer));
    }

    @Test
    public void convertsClassesToInternalNames() {
        assertEquals("java/lang/String", TypeUtils.getInternalName(String.class));
        assertEquals("java/util/Map$Entry", TypeUtils.getInternalName(java.util.Map.Entry.class));
        assertEquals("int", TypeUtils.getInternalName(int.class));
        assertEquals("java/util/List", TypeUtils.getInternalName(List.class));
        assertThrows(IllegalArgumentException.class, () -> TypeUtils.getInternalName(null));
    }

    @Test
    public void measuresTypesInWords() {
        assertTrue(TypeUtils.isSingleWord(PrimitiveTypes.Integer));
        assertTrue(TypeUtils.isSingleWord(Types.String));
        assertTrue(TypeUtils.isSingleWord(PrimitiveTypes.Float));
        assertFalse(TypeUtils.isSingleWord(PrimitiveTypes.Long));
        assertFalse(TypeUtils.isSingleWord(PrimitiveTypes.Double));
        assertFalse(TypeUtils.isSingleWord(PrimitiveTypes.Void));
        assertTrue(TypeUtils.isDoubleWord(PrimitiveTypes.Long));
        assertTrue(TypeUtils.isDoubleWord(PrimitiveTypes.Double));
        assertFalse(TypeUtils.isDoubleWord(PrimitiveTypes.Integer));
        assertFalse(TypeUtils.isDoubleWord(Types.Long));
        assertTrue(TypeUtils.isSubWordOrInt32(PrimitiveTypes.Byte));
        assertTrue(TypeUtils.isSubWordOrInt32(PrimitiveTypes.Boolean));
        assertTrue(TypeUtils.isSubWordOrInt32(PrimitiveTypes.Character));
        assertTrue(TypeUtils.isSubWordOrInt32(PrimitiveTypes.Short));
        assertTrue(TypeUtils.isSubWordOrInt32(PrimitiveTypes.Integer));
        assertFalse(TypeUtils.isSubWordOrInt32(PrimitiveTypes.Long));
        assertFalse(TypeUtils.isSubWordOrInt32(Types.String));
    }

    @Test
    public void classifiesKindsOfPrimitives() {
        assertTrue(TypeUtils.isNumeric(TypeKind.INT));
        assertTrue(TypeUtils.isNumeric(TypeKind.DOUBLE));
        assertFalse(TypeUtils.isNumeric(TypeKind.VOID));
        assertFalse(TypeUtils.isNumeric(TypeKind.DECLARED));
        assertTrue(TypeUtils.isIntegral(TypeKind.LONG));
        assertTrue(TypeUtils.isIntegral(TypeKind.CHAR));
        assertFalse(TypeUtils.isIntegral(TypeKind.FLOAT));
        assertFalse(TypeUtils.isIntegral(TypeKind.DOUBLE));
        assertFalse(TypeUtils.isIntegral(TypeKind.DECLARED));
        assertTrue(TypeUtils.isSubWordOrInt32(TypeKind.SHORT));
        assertFalse(TypeUtils.isSubWordOrInt32(TypeKind.LONG));
        assertTrue(TypeUtils.isSingleWord(TypeKind.INT));
        assertFalse(TypeUtils.isDoubleWord(TypeKind.FLOAT));
    }

    @Test
    public void reportsTheBitWidthOfPrimitives() {
        assertEquals(1, TypeUtils.bitWidth(PrimitiveTypes.Boolean));
        assertEquals(8, TypeUtils.bitWidth(PrimitiveTypes.Byte));
        assertEquals(16, TypeUtils.bitWidth(PrimitiveTypes.Character));
        assertEquals(16, TypeUtils.bitWidth(PrimitiveTypes.Short));
        assertEquals(32, TypeUtils.bitWidth(PrimitiveTypes.Integer));
        assertEquals(64, TypeUtils.bitWidth(PrimitiveTypes.Long));
        assertEquals(32, TypeUtils.bitWidth(PrimitiveTypes.Float));
        assertEquals(64, TypeUtils.bitWidth(PrimitiveTypes.Double));
        assertEquals(32, TypeUtils.bitWidth(TypeKind.INT));
    }
}
