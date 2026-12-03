/*
 * OutputLine.java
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
 * A line to print, with the original line number to show in front of it, if known.
 */
final class OutputLine {
    final SourceLine source;
    int lineNumber = LineNumberPrintWriter.NO_LINE_NUMBER;

    OutputLine(final SourceLine source) {
        this.source = source;
    }

    String trimmed() {
        return source.text().trim();
    }

    boolean tryAppend(final OutputLine next) {
        if (!source.tryAppend(next.source)) {
            return false;
        }

        if (lineNumber == LineNumberPrintWriter.NO_LINE_NUMBER) {
            lineNumber = next.lineNumber;
        }

        return true;
    }
}
