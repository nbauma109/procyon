/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by Claude Sonnet 5.6
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 */

package com.strobel.decompiler.modern;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Removes the copies which stand for the operand stack, where nothing else
 * reads them, and restores the source positions of catch parameters,
 * resources and returned values.
 */
final class Cleanup {
    private final ILFunction function;

    private Cleanup(final ILFunction function) { this.function = function; }

    static void apply(final ILFunction function) {
        final Cleanup cleanup = new Cleanup(function);
        cleanup.visit(function.body);
        function.locals.removeIf(local -> local instanceof ILFunction.Declaration &&
            ((ILFunction.Declaration) local).placeholder &&
            cleanup.uses(((ILFunction.Declaration) local).variable) == 1);
    }

    private void visit(final List<ILFunction.Statement> statements) {
        for (final ILFunction.Statement statement : statements) {
            if (statement instanceof ILFunction.TryCatch)
                for (final ILFunction.CatchClause clause : ((ILFunction.TryCatch) statement).catches)
                    catchParameter(clause);
            for (final List<ILFunction.Statement> child : LocalDeclarations.children(statement)) visit(child);
        }
        // Other list types are fixed views which the structurers share.
        if (!(statements instanceof ArrayList)) return;
        for (int i = 0; i + 1 < statements.size(); i++)
            if (copy(statements, i) || resource(statements, i) || returned(statements, i)) i = Math.max(-1, i - 2);
    }

    /** {@code T t = value; target = t;} */
    private boolean copy(final List<ILFunction.Statement> statements, final int i) {
        if (!(statements.get(i) instanceof ILFunction.Declaration) ||
            !(statements.get(i + 1) instanceof ILFunction.Assignment)) return false;
        final ILFunction.Declaration temporary = (ILFunction.Declaration) statements.get(i);
        final ILFunction.Assignment assignment = (ILFunction.Assignment) statements.get(i + 1);
        final ILFunction.Declaration target = declaration(assignment.target);
        if (assignment.value != temporary.variable || target == null ||
            !target.sourceType.equals(temporary.sourceType) || uses(temporary.variable) != 2) return false;
        statements.set(i, new ILFunction.Assignment(assignment.target, temporary.initial));
        statements.remove(i + 1);
        return true;
    }

    /** {@code r = value; try (R other = r)} */
    private boolean resource(final List<ILFunction.Statement> statements, final int i) {
        if (!(statements.get(i) instanceof ILFunction.Assignment) ||
            !(statements.get(i + 1) instanceof ILFunction.TryResource)) return false;
        final ILFunction.Assignment assignment = (ILFunction.Assignment) statements.get(i);
        final ILFunction.TryResource region = (ILFunction.TryResource) statements.get(i + 1);
        final ILFunction.Declaration variable = declaration(assignment.target);
        if (variable == null || region.resource != assignment.target ||
            !variable.sourceType.equals(region.sourceType)) return false;
        final Pattern name = name(assignment.target);
        // Its declaration, this assignment and the region are the only uses.
        if (uses(assignment.target) != 2 + LocalDeclarations.count(region, name)) return false;
        statements.set(i, new ILFunction.TryResource(region.body, region.sourceType,
            assignment.target.render(), assignment.value, region.ecj));
        statements.remove(i + 1);
        function.locals.remove(variable);
        return true;
    }

    /** {@code try { t = value; } return t;} */
    private boolean returned(final List<ILFunction.Statement> statements, final int i) {
        if (!(statements.get(i + 1) instanceof ILFunction.Return)) return false;
        final ILFunction.Expression result = ((ILFunction.Return) statements.get(i + 1)).value;
        final ILFunction.Declaration variable = result == null ? null : declaration(result);
        if (variable == null || uses(result) != 3) return false;
        final ILFunction.Statement region = statements.get(i);
        final List<ILFunction.Statement> body;
        if (region instanceof ILFunction.TryResource) body = ((ILFunction.TryResource) region).body;
        else if (region instanceof ILFunction.TryCatch) {
            for (final ILFunction.CatchClause clause : ((ILFunction.TryCatch) region).catches)
                if (!exits(clause.handler)) return false;
            body = ((ILFunction.TryCatch) region).body;
        }
        else return false;
        if (!(body instanceof ArrayList) || body.isEmpty() ||
            !(body.get(body.size() - 1) instanceof ILFunction.Assignment)) return false;
        final ILFunction.Assignment assignment = (ILFunction.Assignment) body.get(body.size() - 1);
        if (assignment.target != result) return false;
        body.set(body.size() - 1, new ILFunction.Return(assignment.value));
        statements.remove(i + 1);
        function.locals.remove(variable);
        return true;
    }

    private static boolean exits(final List<ILFunction.Statement> statements) {
        if (statements.isEmpty()) return false;
        final ILFunction.Statement last = statements.get(statements.size() - 1);
        return last instanceof ILFunction.Return || last instanceof ILFunction.Throw;
    }

    /** {@code catch (X c) { s = c; e = s;} } declares e directly. */
    private void catchParameter(final ILFunction.CatchClause clause) {
        final List<ILFunction.Statement> handler = clause.handler;
        if (!(handler instanceof ArrayList) || handler.size() < 2 ||
            !(handler.get(0) instanceof ILFunction.Assignment) ||
            !(handler.get(1) instanceof ILFunction.Assignment)) return;
        final ILFunction.Assignment first = (ILFunction.Assignment) handler.get(0);
        final ILFunction.Assignment second = (ILFunction.Assignment) handler.get(1);
        final ILFunction.Declaration slot = declaration(first.target), variable = declaration(second.target);
        if (first.value != clause.exception || second.value != first.target || slot == null || variable == null ||
            !variable.sourceType.equals(clause.sourceType)) return;
        // The stack copy: its declaration, and the two statements.
        if (uses(first.target) != 3) return;
        final Pattern name = name(second.target);
        int inside = 0;
        for (final ILFunction.Statement statement : handler) inside += LocalDeclarations.count(statement, name);
        if (uses(second.target) != 1 + inside) return;
        clause.exception = second.target;
        handler.subList(0, 2).clear();
        function.locals.remove(slot);
        function.locals.remove(variable);
    }

    /** The placeholder declaration of a local variable. */
    private ILFunction.Declaration declaration(final ILFunction.Expression variable) {
        for (final ILFunction.Statement local : function.locals)
            if (local instanceof ILFunction.Declaration && ((ILFunction.Declaration) local).placeholder &&
                ((ILFunction.Declaration) local).variable == variable) return (ILFunction.Declaration) local;
        return null;
    }

    private static Pattern name(final ILFunction.Expression variable) {
        return Pattern.compile("(?<![\\w$])" + Pattern.quote(variable.render()) + "(?![\\w$])");
    }

    /** Occurrences of the name in the declarations and the body. */
    private int uses(final ILFunction.Expression variable) {
        final StringBuilder out = new StringBuilder();
        ILFunction.emitAll(function.locals, out, "");
        ILFunction.emitAll(function.body, out, "");
        final Matcher matcher = name(variable).matcher(out);
        int count = 0;
        while (matcher.find()) count++;
        return count;
    }
}
