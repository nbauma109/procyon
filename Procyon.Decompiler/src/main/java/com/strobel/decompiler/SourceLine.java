/*
 * SourceLine.java
 *
 * This source code is subject to terms and conditions of the Apache License, Version 2.0.
 * A copy of the license can be found in the License.html file at the root of this distribution.
 * By using this source code in any fashion, you are agreeing to be bound by the terms of the
 * Apache License, Version 2.0.
 *
 * You must not remove this notice, or any other, from this software.
 */

package com.strobel.decompiler;

/**
 * A line of Java source, along with the lexical state needed to know whether it may be moved,
 * dropped or prefixed without changing the meaning of the code.
 */
final class SourceLine {

    /**
     * What a line leaves open for the next one.
     */
    enum State {
        CODE,
        BLOCK_COMMENT,
        TEXT_BLOCK
    }

    private final State _startState;
    private State _endState;
    private String _text;
    private int _lineComment;

    SourceLine(final String text, final State startState) {
        _text = text;
        _startState = startState;
        scan();
    }

    String text() {
        return _text;
    }

    State endState() {
        return _endState;
    }

    /**
     * Whether a comment may be inserted at the beginning of the line.
     */
    boolean startsInCode() {
        return _startState == State.CODE;
    }

    boolean isBlank() {
        return _startState != State.TEXT_BLOCK && _text.trim().isEmpty();
    }

    /**
     * Removes the brace which ends a line opening a block.
     */
    void removeOpeningBrace() {
        _text = _text.substring(0, _text.lastIndexOf('{')).replaceAll("\\s+$", "");
        scan();
    }

    /**
     * Appends the given line to this one, if this can be done without changing the meaning of
     * either.  A trailing line comment is turned into a block comment to make room.
     *
     * @return whether the line was appended
     */
    boolean tryAppend(final SourceLine next) {
        if (_endState == State.TEXT_BLOCK) {
            return false;
        }

        String head = _text;

        if (_lineComment >= 0) {
            final String comment = _text.substring(_lineComment + 2);

            if (comment.contains("*/")) {
                return false;
            }

            head = _text.substring(0, _lineComment) + "/*" + comment + " */";
        }

        int start = 0;

        if (_endState == State.CODE) {
            while (start < next._text.length() && Character.isWhitespace(next._text.charAt(start))) {
                start++;
            }
        }

        _text = head + "  " + next._text.substring(start);
        scan();

        return true;
    }

    private void scan() {
        State state = _startState;

        _lineComment = -1;

        final int length = _text.length();

        for (int i = 0; i < length; i++) {
            final char c = _text.charAt(i);

            if (state == State.BLOCK_COMMENT) {
                if (_text.startsWith("*/", i)) {
                    state = State.CODE;
                    i++;
                }
            }
            else if (state == State.TEXT_BLOCK) {
                if (c == '\\') {
                    i++;
                }
                else if (_text.startsWith("\"\"\"", i)) {
                    state = State.CODE;
                    i += 2;
                }
            }
            else if (_text.startsWith("//", i)) {
                _lineComment = i;
                break;
            }
            else if (_text.startsWith("/*", i)) {
                state = State.BLOCK_COMMENT;
                i++;
            }
            else if (_text.startsWith("\"\"\"", i)) {
                state = State.TEXT_BLOCK;
                i += 2;
            }
            else if (c == '"' || c == '\'') {
                while (++i < length && _text.charAt(i) != c) {
                    if (_text.charAt(i) == '\\') {
                        i++;
                    }
                }
            }
        }

        _endState = state;
    }
}
