package com.strobel.decompiler.ast;

import com.strobel.assembler.ir.FrameValue;
import com.strobel.assembler.ir.Instruction;
import com.strobel.assembler.ir.OpCode;
import com.strobel.assembler.metadata.*;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.Assert.assertSame;

public class AstBuilderVariableScopeTests {
    private static final int SCOPE_START = 10;

    private static final class Scope {
        final MethodDefinition method = MetadataSystem.instance().lookupType("java/lang/Object").resolve().getDeclaredMethods().get(0);
        final VariableDefinitionCollection variables = new VariableDefinitionCollection(method);
        final VariableReference unnamed = variables.makeReference(0, BuiltinTypes.Object);
        final VariableDefinition named = named("pattern");
        final AstBuilder.ByteCode store = byteCode(2, AstCode.Store, unnamed);
        final Instruction target = Instruction.create(OpCode.ALOAD_0);
        final AstBuilder.ByteCode jump = byteCode(3, AstCode.Goto, target);
        final AstBuilder.ByteCode load = byteCode(SCOPE_START, AstCode.Load, named);
        final List<AstBuilder.ByteCode> body = new ArrayList<>(Arrays.asList(store, jump, load));

        Scope() {
            target.setOffset(SCOPE_START);
            store.next = jump;
            load.variablesBefore = state(store);
        }

        VariableDefinition named(final String name) {
            final VariableDefinition variable = new VariableDefinition(0, name, method, BuiltinTypes.Object);
            variable.setScopeStart(SCOPE_START);
            variable.setScopeEnd(20);
            variable.setFromMetadata(true);
            return variable;
        }

        void addAccess(final Object operand, final AstBuilder.ByteCode... definitions) {
            final AstBuilder.ByteCode access = byteCode(12, AstCode.Load, operand);
            access.variablesBefore = state(definitions);
            body.add(access);
        }
    }

    private static AstBuilder.ByteCode byteCode(final int offset, final AstCode code, final Object operand) {
        final AstBuilder.ByteCode result = new AstBuilder.ByteCode();
        result.offset = offset;
        result.code = code;
        result.operand = operand;
        return result;
    }

    private static AstBuilder.VariableSlot[] state(final AstBuilder.ByteCode... definitions) {
        return new AstBuilder.VariableSlot[] { new AstBuilder.VariableSlot(FrameValue.EMPTY, definitions) };
    }

    private static void rejects(final Consumer<Scope> change) {
        final Scope scope = new Scope();
        change.accept(scope);
        final Object operand = scope.store.operand;
        new AstBuilder().recoverStoresBeforeVariableScope(scope.body);
        assertSame(operand, scope.store.operand);
    }

    @Test
    public void recoversOnlyTheUniqueStoreJumpingToTheNamedScope() {
        final Scope scope = new Scope();
        scope.addAccess(scope.named, scope.store);
        new AstBuilder().recoverStoresBeforeVariableScope(scope.body);
        assertSame(scope.named, scope.store.operand);
    }

    @Test
    public void rejectsLoadsWithoutAMatchingDebugScopeOrUniqueDefinition() {
        rejects(s -> s.load.operand = s.unnamed);
        rejects(s -> s.named.setFromMetadata(false));
        rejects(s -> s.named.setScopeStart(9));
        rejects(s -> s.load.variablesBefore = state());
        rejects(s -> s.load.variablesBefore = state(s.store, byteCode(1, AstCode.Store, s.unnamed)));
    }

    @Test
    public void rejectsStoresWithoutTheRequiredShape() {
        rejects(s -> s.store.code = AstCode.Nop);
        rejects(s -> s.store.operand = null);
        rejects(s -> s.store.operand = s.named);
        rejects(s -> s.store.next = null);
        rejects(s -> s.jump.code = AstCode.Nop);
        rejects(s -> s.jump.operand = null);
        rejects(s -> s.target.setOffset(11));
        rejects(s -> s.store.operand = s.variables.makeReference(0, BuiltinTypes.Integer));
        rejects(s -> s.store.operand = s.variables.makeReference(1, BuiltinTypes.Object));
    }

    @Test
    public void rejectsStoresReachingAnUnnamedOrDifferentVariable() {
        rejects(s -> s.addAccess(s.unnamed, s.store));
        rejects(s -> s.addAccess(s.named("other"), s.store));
    }

    @Test
    public void ignoresUnrelatedAccesses() {
        final Scope scope = new Scope();
        scope.addAccess(scope.unnamed);
        scope.addAccess(scope.variables.makeReference(1, BuiltinTypes.Object), scope.store);
        new AstBuilder().recoverStoresBeforeVariableScope(scope.body);
        assertSame(scope.named, scope.store.operand);
    }
}
