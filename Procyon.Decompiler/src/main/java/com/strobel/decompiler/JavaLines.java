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

    private static final Pattern TYPE_ARGUMENTS = Pattern.compile("<[^<>]*>");

    private static final Pattern ARRAY_BRACKETS = Pattern.compile("\\[\\s*\\]");

    private static final Pattern VARIABLE = Pattern.compile("^[\\w$.]+\\s+[\\w$]+\\s*([;,]|=(?!=)).*");

    private JavaLines() {
    }

    static boolean isTypeHeader(final String line) {
        return TYPE_HEADER.matcher(line).find();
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

        String text = statement.startsWith("final ") ? statement.substring("final ".length()).trim() : statement;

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
