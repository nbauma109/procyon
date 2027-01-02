/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 * Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
 */

package com.strobel.decompiler.modern;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Prove blank instance finals are initialized exactly once on every normal
 * constructor exit. Unsupported control flow fails closed instead of emitting
 * a Java declaration that cannot be definitely assigned. */
final class FinalFieldInitialization {
    private static final class State {
        final Set<String> must = new HashSet<>(), may = new HashSet<>();

        State(final Set<String> assigned) {
            must.addAll(assigned);
            may.addAll(assigned);
        }

        State(final State source) {
            must.addAll(source.must);
            may.addAll(source.may);
        }

        static State merge(final State a, final State b) {
            if (a == null) return b;
            if (b == null) return a;
            a.must.retainAll(b.must);
            a.may.addAll(b.may);
            return a;
        }
    }

    static void validate(final ILFunction function, final Set<String> fields) {
        final State initial = new State(function.delegatedConstructorDescriptor == null ?
            java.util.Collections.emptySet() : fields);
        final State end = flow(function.body, initial, fields);
        if (end != null) requireComplete(end, fields);
    }

    static void validateDelegation(final Map<String, String> constructors) {
        for (final String descriptor : constructors.keySet()) {
            final Set<String> seen = new HashSet<>();
            String target = descriptor;
            while (target != null) {
                if (!seen.add(target) || !constructors.containsKey(target))
                    throw unsupported("invalid constructor delegation " + target);
                target = constructors.get(target);
            }
        }
    }

    private static State flow(final List<ILFunction.Statement> body, State state, final Set<String> fields) {
        for (final ILFunction.Statement statement : body) {
            if (state == null) throw unsupported("unreachable constructor statement");
            if (statement instanceof ILFunction.Assignment) {
                final String field = ((ILFunction.Assignment) statement).initializedField;
                if (field != null && fields.contains(field)) {
                    if (!state.may.add(field)) throw unsupported("repeated assignment to " + field);
                    state.must.add(field);
                }
            }
            else if (statement instanceof ILFunction.If) {
                final ILFunction.If branch = (ILFunction.If) statement;
                state = State.merge(flow(branch.taken, new State(state), fields),
                                    flow(branch.notTaken, new State(state), fields));
            }
            else if (statement instanceof ILFunction.Return) {
                requireComplete(state, fields);
                state = null;
            }
            else if (statement instanceof ILFunction.Throw) state = null;
            else if (!(statement instanceof ILFunction.ExpressionStatement ||
                       statement instanceof ILFunction.Declaration)) {
                // For now, complex regions are safe only after initialization
                // and when none of their nested statements write a blank final.
                requireComplete(state, fields);
                if (statement instanceof ILFunction.Jump || writesField(statement, fields))
                    throw unsupported("complex constructor initialization");
            }
        }
        return state;
    }

    private static boolean writesField(final List<ILFunction.Statement> body, final Set<String> fields) {
        for (final ILFunction.Statement statement : body)
            if (writesField(statement, fields)) return true;
        return false;
    }

    private static boolean writesField(final ILFunction.Statement statement, final Set<String> fields) {
        if (statement instanceof ILFunction.Assignment)
            return fields.contains(((ILFunction.Assignment) statement).initializedField);
        if (statement instanceof ILFunction.If) {
            final ILFunction.If branch = (ILFunction.If) statement;
            return writesField(branch.taken, fields) || writesField(branch.notTaken, fields);
        }
        if (statement instanceof ILFunction.Loop) {
            final ILFunction.Loop loop = (ILFunction.Loop) statement;
            return writesField(loop.header, fields) || writesField(loop.body, fields);
        }
        if (statement instanceof ILFunction.TryCatch) {
            final ILFunction.TryCatch region = (ILFunction.TryCatch) statement;
            if (writesField(region.body, fields)) return true;
            for (final ILFunction.CatchClause clause : region.catches)
                if (writesField(clause.handler, fields)) return true;
            return false;
        }
        if (statement instanceof ILFunction.TryFinally) {
            final ILFunction.TryFinally region = (ILFunction.TryFinally) statement;
            return writesField(region.body, fields) || writesField(region.cleanup, fields);
        }
        if (statement instanceof ILFunction.Synchronized)
            return writesField(((ILFunction.Synchronized) statement).body, fields);
        if (statement instanceof ILFunction.TryResource)
            return writesField(((ILFunction.TryResource) statement).body, fields);
        if (statement instanceof ILFunction.LabeledBlock)
            return writesField(((ILFunction.LabeledBlock) statement).body, fields);
        if (statement instanceof ILFunction.Switch) {
            for (final ILFunction.Switch.Section section : ((ILFunction.Switch) statement).sections)
                if (writesField(section.body, fields)) return true;
        }
        return false;
    }

    private static void requireComplete(final State state, final Set<String> fields) {
        if (!state.must.containsAll(fields)) {
            final Set<String> missing = new java.util.TreeSet<>(fields);
            missing.removeAll(state.must);
            throw unsupported("missing assignment to " + missing);
        }
    }

    private static UnsupportedOperationException unsupported(final String detail) {
        return new UnsupportedOperationException("Modern engine: unsupported blank final initialization: " + detail);
    }
}
