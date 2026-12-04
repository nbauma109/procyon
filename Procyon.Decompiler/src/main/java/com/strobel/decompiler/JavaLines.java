/*
 * JavaLines.java
 *
 * This source code is subject to terms and conditions of the Apache License, Version 2.0.
 * A copy of the license can be found in the License.html file at the root of this distribution.
 * By using this source code in any fashion, you are agreeing to be bound by the terms of the
 * Apache License, Version 2.0.
 *
 * You must not remove this notice, or any other, from this software.
 */

package com.strobel.decompiler;

import java.util.regex.Pattern;

/**
 * Recognizes what a trimmed line of decompiled Java source is.
 */
final class JavaLines {

    private static final Pattern TYPE_HEADER = Pattern.compile("\\b(class|interface|enum|record)\\s+[\\w$]+");

    private static final Pattern STATEMENT_HEADER = Pattern.compile("^(\\}|else\\b|catch\\b|finally\\b|switch\\b|synchronized\\s*\\().*");

    /** The headers of the conditional blocks and loops, without the braces around them. */
    private static final Pattern CONDITIONAL_HEADER = Pattern.compile("^(else\\s+if|if|for|while)\\s*\\(.*\\)$");

    private static final Pattern JUMP = Pattern.compile("^(return|throw|yield|break|continue|assert)\\b.*");

    private static final Pattern KEPT_IN_BRACES = Pattern.compile("^(yield|assert)\\b.*");

    private static final Pattern TYPE_ARGUMENTS = Pattern.compile("<[^<>]*>");

    private static final Pattern ARRAY_BRACKETS = Pattern.compile("\\[\\s*\\]");

    private static final Pattern VARIABLE = Pattern.compile("^[\\w$.]+\\s+[\\w$]+\\s*([;,]|=(?!=)).*");

    /** A character beyond ASCII, written as it is or as an escape. */
    private static final Pattern BEYOND_ASCII = Pattern.compile("\\\\u+[0-9a-fA-F]{4}|[^\\p{ASCII}]");

    private static final Pattern CONTINUATION = Pattern.compile("^(else\\b.*|catch\\b.*|finally\\b.*|while\\b.*\\);)$");

    private JavaLines() {
    }

    /**
     * Writes a letter for every character beyond ASCII, so that identifiers made of such characters
     * are recognized as words.
     */
    private static String withPlainNames(final String line) {
        return BEYOND_ASCII.matcher(line).replaceAll("u");
    }

    /**
     * Whether a line carries on the statement which the closing brace before it belongs to.
     */
    static boolean isContinuation(final String line) {
        return CONTINUATION.matcher(line).matches();
    }

    /**
     * Whether a statement may be the body of one which has no braces.  As the printer does when
     * asked to remove braces, they are kept around declarations, and around {@code yield} and
     * {@code assert} statements.
     */
    static boolean canStandWithoutBraces(final String statement) {
        return statement.endsWith(";") && !KEPT_IN_BRACES.matcher(statement).matches() && !isDeclaration(statement);
    }

    static boolean isTypeHeader(final String line) {
        return TYPE_HEADER.matcher(withPlainNames(line)).find();
    }

    static boolean isMethodHeader(final String line) {
        return line.indexOf('(') >= 0 &&
               !isTypeHeader(line) &&
               !STATEMENT_HEADER.matcher(line).matches() &&
               !isOptionalBlockHeader(line.endsWith("{") ? line : line + " {");
    }

    /**
     * Whether the braces of the block a line opens may be omitted around a single simple statement.
     */
    static boolean isOptionalBlockHeader(final String line) {
        if (!line.endsWith("{")) {
            return false;
        }

        final String header = line.substring(line.startsWith("}") ? 1 : 0, line.length() - 1).trim();

        return "else".equals(header) || CONDITIONAL_HEADER.matcher(header).matches();
    }

    /**
     * Whether a statement may declare something, as such a statement may not be the body of one
     * which has no braces.
     */
    static boolean isDeclaration(final String statement) {
        if (statement.startsWith("@")) {
            return true;
        }

        final String plain = withPlainNames(statement);
        String text = plain.startsWith("final ") ? plain.substring("final ".length()).trim() : plain;

        if (JUMP.matcher(text).matches()) {
            return false;
        }

        String previous;

        // Nested type arguments are erased from the inside out.
        do {
            previous = text;
            text = ARRAY_BRACKETS.matcher(TYPE_ARGUMENTS.matcher(text).replaceAll("")).replaceAll("");
        }
        while (!text.equals(previous));

        return VARIABLE.matcher(text).matches();
    }
}
