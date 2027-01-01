/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by Claude Sonnet 5.6
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 */

package com.strobel.decompiler.modern;

/** Which parentheses of a rendered expression are needed. */
final class Precedence {
    private Precedence() { }

    /** Without the parentheses around the whole expression, for positions
     * which already delimit it: a value, an argument or a condition. */
    static String bare(String source) {
        while (source.length() > 1 && source.charAt(0) == '(' && closing(source, 0) == source.length() - 1)
            source = source.substring(1, source.length() - 1);
        return source;
    }

    /** As the target of a member access. */
    static String operand(final String source) {
        final String bare = bare(source);
        return primary(bare) ? bare : "(" + bare + ")";
    }

    private static boolean primary(final String source) {
        final boolean creation = source.startsWith("new ");
        for (int i = creation ? 4 : 0; i < source.length(); i++) {
            final char c = source.charAt(i);
            if (c == '(' || c == '[' && !creation) {
                i = closing(source, i);
                if (i < 0) return false;
            }
            else if (c == '"') i = quoted(source, i);
            else if (c != '.' && !Character.isJavaIdentifierPart(c)) return false;
        }
        return !source.isEmpty() && !Character.isDigit(source.charAt(0)) && source.charAt(0) != '(';
    }

    /** The index of the bracket which closes the one at {@code open}, or -1. */
    private static int closing(final String source, final int open) {
        int depth = 0;
        for (int i = open; i < source.length(); i++) {
            final char c = source.charAt(i);
            if (c == '"' || c == '\'') i = quoted(source, i);
            else if (c == '(' || c == '[' || c == '{') depth++;
            else if ((c == ')' || c == ']' || c == '}') && --depth == 0) return i;
        }
        return -1;
    }

    private static int quoted(final String source, final int open) {
        int i = open + 1;
        while (i < source.length() && source.charAt(i) != source.charAt(open))
            i += source.charAt(i) == '\\' ? 2 : 1;
        return i;
    }
}
