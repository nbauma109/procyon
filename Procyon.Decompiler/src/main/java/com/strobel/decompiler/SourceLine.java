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

    /**
     * Whether another line may be appended to this one without changing the meaning of either.
     */
    boolean canBeFollowed() {
        return _endState != State.TEXT_BLOCK && (_lineComment < 0 || _text.indexOf("*/", _lineComment + 2) < 0);
    }

    boolean endsWithLineComment() {
        return _lineComment >= 0;
    }

    boolean isBlank() {
        return _startState != State.TEXT_BLOCK && _text.trim().isEmpty();
    }

    /**
     * Removes the brace which ends a line opening a block.
     */
    void removeOpeningBrace() {
        int end = _text.lastIndexOf('{');

        while (end > 0 && Character.isWhitespace(_text.charAt(end - 1))) {
            end--;
        }

        _text = _text.substring(0, end);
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
        _lineComment = -1;
        _endState = _startState;

        int i = 0;

        while (i < _text.length()) {
            if (_endState == State.BLOCK_COMMENT) {
                i = scanBlockComment(i);
            }
            else if (_endState == State.TEXT_BLOCK) {
                i = scanTextBlock(i);
            }
            else {
                i = scanCode(i);
            }
        }
    }

    /**
     * Each of these methods reads what starts at the given index and returns the next one.
     */
    private int scanBlockComment(final int i) {
        if (_text.startsWith("*/", i)) {
            _endState = State.CODE;
            return i + 2;
        }

        return i + 1;
    }

    private int scanTextBlock(final int i) {
        if (_text.charAt(i) == '\\') {
            return i + 2;
        }

        if (_text.startsWith("\"\"\"", i)) {
            _endState = State.CODE;
            return i + 3;
        }

        return i + 1;
    }

    private int scanCode(final int i) {
        if (_text.startsWith("//", i)) {
            _lineComment = i;
            return _text.length();
        }

        if (_text.startsWith("/*", i)) {
            _endState = State.BLOCK_COMMENT;
            return i + 2;
        }

        if (_text.startsWith("\"\"\"", i)) {
            _endState = State.TEXT_BLOCK;
            return i + 3;
        }

        final char c = _text.charAt(i);

        return c == '"' || c == '\'' ? endOfLiteral(i, c) : i + 1;
    }

    private int endOfLiteral(final int start, final char quote) {
        int i = start + 1;

        while (i < _text.length() && _text.charAt(i) != quote) {
            i += _text.charAt(i) == '\\' ? 2 : 1;
        }

        return i + 1;
    }
}
