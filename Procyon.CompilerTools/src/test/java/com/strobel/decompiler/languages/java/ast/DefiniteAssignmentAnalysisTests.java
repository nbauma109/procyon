package com.strobel.decompiler.languages.java.ast;

import org.junit.Test;

import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class DefiniteAssignmentAnalysisTests {
    @Test
    public void testUnassignedVariableUsesViewReflectsAnalysis() {
        final IdentifierExpression use = new IdentifierExpression("value");
        final DefiniteAssignmentAnalysis analysis = new DefiniteAssignmentAnalysis(
            new ReturnStatement(use),
            node -> null
        );
        final List<IdentifierExpression> uses = analysis.getUnassignedVariableUses();

        assertTrue(uses.isEmpty());

        analysis.analyze("value", DefiniteAssignmentStatus.DEFINITELY_NOT_ASSIGNED);

        assertEquals(Collections.singletonList(use), uses);
        assertSame(uses, analysis.getUnassignedVariableUses());

        analysis.analyze("value", DefiniteAssignmentStatus.DEFINITELY_ASSIGNED);

        assertTrue(uses.isEmpty());
        assertSame(uses, analysis.getUnassignedVariableUses());
    }

    @Test
    public void testUnassignedVariableUsesViewRejectsModification() {
        final IdentifierExpression use = new IdentifierExpression("value");
        final DefiniteAssignmentAnalysis analysis = new DefiniteAssignmentAnalysis(
            new ReturnStatement(use),
            node -> null
        );

        analysis.analyze("value", DefiniteAssignmentStatus.DEFINITELY_NOT_ASSIGNED);

        final List<IdentifierExpression> uses = analysis.getUnassignedVariableUses();
        assertEquals(Collections.singletonList(use), uses);
        assertThrows(UnsupportedOperationException.class, () -> uses.remove(0));
    }
}
