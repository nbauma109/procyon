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

/** Moves a variable's declaration to its first assignment, when every use
 * follows that assignment in the same statement list.
 */
final class LocalDeclarations {
    private LocalDeclarations() { }

    static void sink(final ILFunction function) {
        for (int i = function.locals.size() - 1; i >= 0; i--) {
            if (!(function.locals.get(i) instanceof ILFunction.Declaration)) continue;
            final ILFunction.Declaration declaration = (ILFunction.Declaration) function.locals.get(i);
            if (!declaration.placeholder) continue;
            final Pattern name = Pattern.compile("(?<![\\w$])" +
                Pattern.quote(declaration.variable.render()) + "(?![\\w$])");
            if (place(function.body, declaration, name)) function.locals.remove(i);
        }
    }

    private static boolean place(final List<ILFunction.Statement> statements,
            final ILFunction.Declaration declaration, final Pattern name) {
        int first = -1, users = 0;
        for (int i = 0; i < statements.size(); i++)
            if (count(statements.get(i), name) != 0) {
                if (first < 0) first = i;
                users++;
            }
        if (first < 0) return false;
        final ILFunction.Statement statement = statements.get(first);
        if (statement instanceof ILFunction.Assignment) {
            final ILFunction.Assignment assignment = (ILFunction.Assignment) statement;
            if (assignment.target != declaration.variable || name.matcher(assignment.value.render()).find())
                return false;
            try {
                statements.set(first, new ILFunction.Declaration(declaration.sourceType,
                    declaration.variable, assignment.value));
            }
            catch (UnsupportedOperationException immutable) {
                return false;
            }
            return true;
        }
        if (users != 1) return false;
        final int total = count(statement, name);
        for (final List<ILFunction.Statement> child : children(statement)) {
            int inside = 0;
            for (final ILFunction.Statement nested : child) inside += count(nested, name);
            if (inside == total) return place(child, declaration, name);
        }
        return false;
    }

    static int count(final ILFunction.Statement statement, final Pattern name) {
        final StringBuilder out = new StringBuilder();
        statement.emit(out, "");
        final Matcher matcher = name.matcher(out);
        int count = 0;
        while (matcher.find()) count++;
        return count;
    }

    static List<List<ILFunction.Statement>> children(final ILFunction.Statement statement) {
        final List<List<ILFunction.Statement>> result = new ArrayList<>();
        if (statement instanceof ILFunction.If) {
            result.add(((ILFunction.If) statement).taken);
            result.add(((ILFunction.If) statement).notTaken);
        }
        else if (statement instanceof ILFunction.Loop) {
            result.add(((ILFunction.Loop) statement).header);
            result.add(((ILFunction.Loop) statement).body);
        }
        else if (statement instanceof ILFunction.LabeledBlock)
            result.add(((ILFunction.LabeledBlock) statement).body);
        else if (statement instanceof ILFunction.Switch)
            for (final ILFunction.Switch.Section section : ((ILFunction.Switch) statement).sections)
                result.add(section.body);
        else if (statement instanceof ILFunction.TryCatch) {
            result.add(((ILFunction.TryCatch) statement).body);
            for (final ILFunction.CatchClause clause : ((ILFunction.TryCatch) statement).catches)
                result.add(clause.handler);
        }
        else if (statement instanceof ILFunction.TryFinally) {
            result.add(((ILFunction.TryFinally) statement).body);
            result.add(((ILFunction.TryFinally) statement).cleanup);
        }
        else if (statement instanceof ILFunction.Synchronized)
            result.add(((ILFunction.Synchronized) statement).body);
        else if (statement instanceof ILFunction.TryResource)
            result.add(((ILFunction.TryResource) statement).body);
        return result;
    }
}
