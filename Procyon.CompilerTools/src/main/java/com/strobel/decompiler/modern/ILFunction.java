package com.strobel.decompiler.modern;

import org.objectweb.asm.Type;
import java.util.ArrayList;
import java.util.List;

/** Typed, expression-based intermediate representation, independent of the legacy bytecode AST. */
final class ILFunction {
    interface Expression {
        Type type();
        default StackType stackType() { return StackType.of(type()); }
        String render();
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

    static final class Binary implements Expression {
        private final Expression left, right;
        private final String operator;

        Binary(final Expression left, final String operator, final Expression right) {
            this.left = left;
            this.operator = operator;
            this.right = right;
        }

        public Type type() { return left.type(); }
        public String render() {
            return "(" + left.render() + " " + operator + " " + right.render() + ")";
        }
    }

    static final class Conditional implements Expression {
        private final Expression left, right, taken, notTaken;
        private final String comparison;
        Conditional(final Expression left, final String comparison, final Expression right,
                    final Expression taken, final Expression notTaken) {
            this.left = left;
            this.comparison = comparison;
            this.right = right;
            this.taken = taken;
            this.notTaken = notTaken;
        }
        public Type type() { return taken.type(); }
        public String render() {
            return "(" + left.render() + " " + comparison + " " + right.render() +
                " ? " + taken.render() + " : " + notTaken.render() + ")";
        }
    }

    final List<Expression> returns = new ArrayList<>();
    boolean constructor;
}
