/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 * Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
 */

package com.strobel.decompiler.modern;

import org.objectweb.asm.Type;
import java.util.ArrayList;
import java.util.List;

/** Typed expressions, statements and basic blocks, independent of the legacy AST. */
final class ILFunction {
    interface Expression {
        Type type();
        default StackType stackType() { return StackType.of(type()); }
        String render();
    }

    interface Statement {
        void emit(StringBuilder out, String indent);
    }

    static final class Value implements Expression {
        private final Type type;
        private final String source;

        Value(final Type type, final String source) {
            this.type = type;
            this.source = source;
        }

        public Type type() { return type; }
        public String render() { return source; }
    }

    /** A reference cast, which keeps the expression it applies to. */
    static final class Cast implements Expression {
        private final Type type;
        private final String source;
        final Expression operand;
        Cast(final Type type, final String sourceType, final Expression operand) {
            this.type = type;
            this.operand = operand;
            this.source = "((" + sourceType + ") " + operand.render() + ")";
        }
        public Type type() { return type; }
        public String render() { return source; }
    }

    /** A lambda with the cast which gives it a target type. */
    static final class Lambda implements Expression {
        private final Type type;
        private final String source;
        /** The lambda itself, for positions which already have the type. */
        final String lambda;
        /** The equivalent method reference, where the target type is generic. */
        final String reference;
        Lambda(final Type type, final String sourceType, final String lambda, final String reference) {
            this.reference = reference;
            this.type = type;
            this.lambda = lambda;
            this.source = "((" + sourceType + ") (" + lambda + "))";
        }
        public Type type() { return type; }
        public String render() { return source; }
    }

    /** JVM uninitialized reference: identity is the NEW instruction, not its type. */
    static final class Uninitialized implements Expression {
        private final Type type;
        Uninitialized(final Type type) { this.type = type; }
        public Type type() { return type; }
        public String render() {
            throw new UnsupportedOperationException("Modern engine: uninitialized object escaped constructor");
        }
    }

    static final class NewObject implements Expression {
        final Type type;
        final List<Expression> arguments;
        final String sourceType;
        final Expression qualifier;
        NewObject(final String sourceType, final Type type, final List<Expression> arguments) {
            this(sourceType, type, arguments, null);
        }
        NewObject(final String sourceType, final Type type, final List<Expression> arguments, final Expression qualifier) {
            this.qualifier = qualifier;
            this.sourceType = sourceType;
            this.type = type;
            this.arguments = arguments;
        }
        public Type type() { return type; }
        public String render() {
            final StringBuilder out = new StringBuilder();
            if (qualifier != null) out.append(Precedence.operand(qualifier.render())).append('.');
            out.append("new ").append(sourceType).append('(');
            for (int i = 0; i < arguments.size(); i++) {
                if (i != 0) out.append(", ");
                out.append(Precedence.bare(arguments.get(i).render()));
            }
            return out.append(')').toString();
        }
    }

    static final class Binary implements Expression {
        private final Expression left, right;
        private final String operator;
        private final Type type;

        Binary(final Expression left, final String operator, final Expression right) {
            this(left.type(), left, operator, right);
        }

        Binary(final Type type, final Expression left, final String operator, final Expression right) {
            this.type = type;
            this.left = left;
            this.operator = operator;
            this.right = right;
        }

        public Type type() { return type; }
        public String render() {
            return "(" + left.render() + " " + operator + " " + right.render() + ")";
        }
    }

    static final class Field implements Expression {
        final Type type;
        final String target, name;

        Field(final Type type, final String target, final String name) {
            this.type = type;
            this.target = target;
            this.name = name;
        }

        public Type type() { return type; }
        public String render() { return target + "." + name; }
    }

    static final class Call implements Expression {
        final Type type;
        final String target, name;
        final List<Expression> arguments;
        /** The object of an instance invocation, when it is an expression. */
        Expression receiver;

        Call(final Type type, final String target, final String name, final List<Expression> arguments) {
            this.type = type;
            this.target = target;
            this.name = name;
            this.arguments = arguments;
        }

        public Type type() { return type; }
        public String render() {
            final StringBuilder out = new StringBuilder();
            if (target != null) out.append(target).append('.');
            out.append(name).append('(');
            for (int i = 0; i < arguments.size(); i++) {
                if (i != 0) out.append(", ");
                out.append(Precedence.bare(arguments.get(i).render()));
            }
            return out.append(')').toString();
        }
    }

    static final class Assignment implements Statement {
        final Expression target, value;
        final String initializedField;

        Assignment(final Expression target, final Expression value) {
            this(target, value, null);
        }

        Assignment(final Expression target, final Expression value, final String initializedField) {
            this.target = target;
            this.value = value;
            this.initializedField = initializedField;
        }

        public void emit(final StringBuilder out, final String indent) {
            out.append(indent).append(target.render()).append(" = ").append(Precedence.bare(value.render())).append(";\n");
        }
    }

    static final class Declaration implements Statement {
        final Expression variable, initial;
        final String sourceType;
        /** The initial value only satisfies definite assignment. */
        boolean placeholder;

        Declaration(final String sourceType, final Expression variable, final Expression initial) {
            this.sourceType = sourceType;
            this.variable = variable;
            this.initial = initial;
        }

        public void emit(final StringBuilder out, final String indent) {
            out.append(indent).append(sourceType).append(' ').append(variable.render())
               .append(" = ").append(Precedence.bare(initial.render())).append(";\n");
        }
    }

    static final class Return implements Statement {
        final Expression value;

        Return(final Expression value) { this.value = value; }

        public void emit(final StringBuilder out, final String indent) {
            out.append(indent).append("return");
            if (value != null) out.append(' ').append(Precedence.bare(value.render()));
            out.append(";\n");
        }
    }

    static final class Throw implements Statement {
        final Expression value;
        Throw(final Expression value) { this.value = value; }
        public void emit(final StringBuilder out, final String indent) {
            out.append(indent).append("throw ").append(Precedence.bare(value.render())).append(";\n");
        }
    }

    static final class CatchClause {
        final List<Statement> handler;
        /** The catch parameter. */
        Expression exception;
        final String sourceType;
        CatchClause(final List<Statement> handler, final Expression exception, final String sourceType) {
            this.handler = handler;
            this.exception = exception;
            this.sourceType = sourceType;
        }
    }

    static final class TryCatch implements Statement {
        final List<Statement> body;
        final List<CatchClause> catches;
        TryCatch(final List<Statement> body, final List<Statement> handler, final Expression exception, final String sourceType) {
            this(body, java.util.Collections.singletonList(new CatchClause(handler, exception, sourceType)));
        }
        TryCatch(final List<Statement> body, final List<CatchClause> catches) {
            this.body = body;
            this.catches = catches;
        }
        public void emit(final StringBuilder out, final String indent) {
            out.append(indent).append("try {\n");
            emitAll(body, out, indent + "    ");
            for (final CatchClause clause : catches) {
                out.append(indent).append("} catch (").append(clause.sourceType)
                   .append(' ').append(clause.exception.render()).append(") {\n");
                emitAll(clause.handler, out, indent + "    ");
            }
            out.append(indent).append("}\n");
        }
    }

    static final class Synchronized implements Statement {
        final Expression lock;
        final List<Statement> body;
        Synchronized(final Expression lock, final List<Statement> body) {
            this.lock = lock;
            this.body = body;
        }
        public void emit(final StringBuilder out, final String indent) {
            out.append(indent).append("synchronized (").append(Precedence.bare(lock.render())).append(") {\n");
            emitAll(body, out, indent + "    ");
            out.append(indent).append("}\n");
        }
    }

    static final class TryResource implements Statement {
        final List<Statement> body;
        final String sourceType, resourceName;
        final Expression resource;
        final boolean ecj;
        TryResource(final List<Statement> body, final String sourceType, final String resourceName, final Expression resource) {
            this(body, sourceType, resourceName, resource, false);
        }
        TryResource(final List<Statement> body, final String sourceType, final String resourceName,
                    final Expression resource, final boolean ecj) {
            this.body = body;
            this.sourceType = sourceType;
            this.resourceName = resourceName;
            this.resource = resource;
            this.ecj = ecj;
        }
        public void emit(final StringBuilder out, final String indent) {
            if (ecj) {
                // ECJ explicitly skips self-suppression. Preserve this even
                // when the emitted source is subsequently compiled by javac.
                final String primary = resourceName + "Primary", secondary = resourceName + "Secondary";
                out.append(indent).append("{\n");
                final String inner = indent + "    ";
                out.append(inner).append(sourceType).append(' ').append(resourceName).append(" = ")
                   .append(resource.render()).append(";\n");
                out.append(inner).append("try {\n");
                emitAll(body, out, inner + "    ");
                out.append(inner).append("} catch (java.lang.Throwable ").append(primary).append(") {\n");
                out.append(inner).append("    try {\n");
                out.append(inner).append("        if (").append(resourceName).append(" != null) ")
                   .append(resourceName).append(".close();\n");
                out.append(inner).append("    } catch (java.lang.Throwable ").append(secondary).append(") {\n");
                out.append(inner).append("        if (").append(primary).append(" != ").append(secondary).append(") ")
                   .append(primary).append(".addSuppressed(").append(secondary).append(");\n");
                out.append(inner).append("    }\n");
                out.append(inner).append("    throw ").append(primary).append(";\n");
                out.append(inner).append("}\n");
                out.append(inner).append("if (").append(resourceName).append(" != null) ")
                   .append(resourceName).append(".close();\n");
                out.append(indent).append("}\n");
                return;
            }
            out.append(indent).append("try (").append(sourceType).append(' ').append(resourceName)
               .append(" = ").append(Precedence.bare(resource.render())).append(") {\n");
            emitAll(body, out, indent + "    ");
            out.append(indent).append("}\n");
        }
    }

    static final class TryFinally implements Statement {
        final List<Statement> body, cleanup;
        TryFinally(final List<Statement> body, final List<Statement> cleanup) {
            this.body = body;
            this.cleanup = cleanup;
        }
        public void emit(final StringBuilder out, final String indent) {
            out.append(indent).append("try {\n");
            emitAll(body, out, indent + "    ");
            out.append(indent).append("} finally {\n");
            emitAll(cleanup, out, indent + "    ");
            out.append(indent).append("}\n");
        }
    }

    static final class ExpressionStatement implements Statement {
        final Expression expression;
        ExpressionStatement(final Expression expression) { this.expression = expression; }
        public void emit(final StringBuilder out, final String indent) {
            out.append(indent).append(expression.render()).append(";\n");
        }
    }

    static final class If implements Statement {
        final Expression condition;
        final List<Statement> taken, notTaken;

        If(final Expression condition, final List<Statement> taken, final List<Statement> notTaken) {
            this.condition = condition;
            this.taken = taken;
            this.notTaken = notTaken;
        }

        public void emit(final StringBuilder out, final String indent) {
            out.append(indent).append("if (").append(Precedence.bare(condition.render())).append(") {\n");
            emitAll(taken, out, indent + "    ");
            out.append(indent).append('}');
            if (!notTaken.isEmpty()) {
                out.append(" else {\n");
                emitAll(notTaken, out, indent + "    ");
                out.append(indent).append('}');
            }
            out.append('\n');
        }
    }

    static final class Switch implements Statement {
        static final class Section {
            final List<Integer> keys = new ArrayList<>();
            final List<Statement> body = new ArrayList<>();
            boolean defaultLabel, breakAfter;
        }

        final Expression selector;
        final List<Section> sections;

        final java.util.Map<Integer, String> labels;

        Switch(final Expression selector, final List<Section> sections, final java.util.Map<Integer, String> labels) {
            this.labels = labels;
            this.selector = selector;
            this.sections = sections;
        }

        public void emit(final StringBuilder out, final String indent) {
            out.append(indent).append("switch (").append(Precedence.bare(selector.render())).append(") {\n");
            for (int i = 0; i < sections.size(); i++) {
                final Section section = sections.get(i);
                // The compiler adds a default which does nothing.
                if (section.keys.isEmpty() && section.body.isEmpty() && i == sections.size() - 1 && !labels.isEmpty())
                    break;
                final List<String> cases = new ArrayList<>();
                for (final int key : section.keys)
                    cases.add("case " + (labels.containsKey(key) ? labels.get(key) : String.valueOf(key)) + ":");
                if (section.defaultLabel) cases.add("default:");
                for (int c = 0; c < cases.size(); c++)
                    out.append(indent).append("    ").append(cases.get(c)).append(c + 1 < cases.size() ? "\n" : " {\n");
                emitAll(section.body, out, indent + "        ");
                if (section.breakAfter) out.append(indent).append("        break;\n");
                out.append(indent).append("    }\n");
            }
            out.append(indent).append("}\n");
        }
    }

    /** A returned switch expression over patterns. */
    static final class SwitchReturn implements Statement {
        static final class Arm {
            final String label, value;
            Arm(final String label, final String value) {
                this.label = label;
                this.value = value;
            }
        }

        private final String selector;
        private final List<Arm> arms;

        SwitchReturn(final String selector, final List<Arm> arms) {
            this.selector = selector;
            this.arms = arms;
        }

        public void emit(final StringBuilder out, final String indent) {
            out.append(indent).append("return switch (").append(selector).append(") {\n");
            for (final Arm arm : arms)
                out.append(indent).append("    ").append(arm.label).append(" -> ").append(arm.value).append(";\n");
            out.append(indent).append("};\n");
        }
    }

    /** A forward CFG edge lowered to a Java labeled block exit, or a loop edge. */
    static final class Jump implements Statement {
        final String keyword, label;
        Jump(final String keyword, final String label) { this.keyword = keyword; this.label = label; }
        public void emit(final StringBuilder out, final String indent) {
            out.append(indent).append(keyword).append(' ').append(label).append(";\n");
        }
    }

    static final class LabeledBlock implements Statement {
        final String label;
        final List<Statement> body;
        LabeledBlock(final String label, final List<Statement> body) { this.label = label; this.body = body; }
        public void emit(final StringBuilder out, final String indent) {
            out.append(indent).append(label).append(": {\n");
            emitAll(body, out, indent + "    ");
            out.append(indent).append("}\n");
        }
    }

    static final class Loop implements Statement {
        final Expression condition;
        final List<Statement> header, body;
        final String label;

        Loop(final Expression condition, final List<Statement> header, final List<Statement> body) {
            this(condition, header, body, null);
        }

        Loop(final Expression condition, final List<Statement> header, final List<Statement> body, final String label) {
            this.condition = condition;
            this.header = header;
            this.body = body;
            this.label = label;
        }

        public void emit(final StringBuilder out, final String indent) {
            if (label != null) out.append(indent).append(label).append(":\n");
            if (header.isEmpty()) {
                out.append(indent).append("while (").append(Precedence.bare(condition.render())).append(") {\n");
            }
            else {
                out.append(indent).append("while (true) {\n");
                emitAll(header, out, indent + "    ");
                out.append(indent).append("    if (!(").append(Precedence.bare(condition.render())).append(")) break;\n");
            }
            emitAll(body, out, indent + "    ");
            out.append(indent).append("}\n");
        }
    }

    static void emitAll(final List<Statement> statements, final StringBuilder out, final String indent) {
        for (final Statement statement : statements) statement.emit(out, indent);
    }

    static final class Block {
        int index;
        /** Source labels which replace the integer case keys. */
        final java.util.Map<Integer, String> labels = new java.util.HashMap<>();
        final List<Statement> statements = new ArrayList<>();
        Expression condition, switchValue;
        final java.util.Map<Integer, Integer> cases = new java.util.LinkedHashMap<>();
        int defaultTarget = -1;
        int taken = -1, notTaken = -1;

        Block(final int index) { this.index = index; }

        int[] successors(final int exit) {
            if (switchValue != null) {
                final java.util.Set<Integer> targets = new java.util.LinkedHashSet<>(cases.values());
                targets.add(defaultTarget);
                return targets.stream().mapToInt(Integer::intValue).toArray();
            }
            if (condition != null) return new int[] { taken, notTaken };
            return new int[] { taken < 0 ? exit : taken };
        }
    }

    final List<Statement> locals = new ArrayList<>();
    final List<Block> blocks = new ArrayList<>();
    List<Statement> body = new ArrayList<>();
    boolean constructor;
    String constructorInvocation, delegatedConstructorDescriptor;
}
