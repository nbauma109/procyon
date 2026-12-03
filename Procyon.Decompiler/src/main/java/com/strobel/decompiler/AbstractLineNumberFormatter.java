/*
 * AbstractLineNumberFormatter.java
 *
 * Copyright (c) 2013-2022 Mike Strobel and other contributors
 *
 * This source code is based on Mono.Cecil from Jb Evain, Copyright (c) Jb Evain;
 * and ILSpy/ICSharpCode from SharpDevelop, Copyright (c) AlphaSierraPapa.
 *
 * This source code is subject to terms and conditions of the Apache License, Version 2.0.
 * A copy of the license can be found in the License.html file at the root of this distribution.
 * By using this source code in any fashion, you are agreeing to be bound by the terms of the
 * Apache License, Version 2.0.
 *
 * You must not remove this notice, or any other, from this software.
 */

package com.strobel.decompiler;

import com.strobel.decompiler.languages.LineNumberPosition;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.regex.Pattern;

public abstract class AbstractLineNumberFormatter {

    private static final Pattern TYPE_HEADER = Pattern.compile("\\b(class|interface|enum|record)\\s+[\\w$]+");

    private static final Pattern CONTINUATION_HEADER = Pattern.compile("^(\\}|else\\b|catch\\b|finally\\b).*");

    /** The headers of the conditional blocks and loops, without the braces around them. */
    private static final Pattern CONDITIONAL_HEADER = Pattern.compile("^(else\\s+if|if|for|while)\\s*\\(.*\\)$");

    private static final Pattern JUMP = Pattern.compile("^(return|throw|yield|break|continue|assert)\\b.*");

    private static final Pattern TYPE_ARGUMENTS = Pattern.compile("<[^<>]*>");

    private static final Pattern ARRAY_BRACKETS = Pattern.compile("\\[\\s*\\]");

    private static final Pattern VARIABLE = Pattern.compile("^[\\w$.]+\\s+[\\w$]+\\s*([;,]|=(?!=)).*");

    private final List<LineNumberPosition> _positions;
    private final EnumSet<LineNumberOption> _options;
    private int _overflow;

    /**
     * Constructs an instance.
     * 
     * @param lineNumberPositions a recipe for how to fix the line numbers in 'file'.
     * @param options controls how 'this' represents line numbers in the resulting file
     */
    protected AbstractLineNumberFormatter(
            List<LineNumberPosition> lineNumberPositions,
            EnumSet<LineNumberOption> options) {
        _positions = lineNumberPositions;
        _options = (options == null ? EnumSet.noneOf(LineNumberOption.class) : options);
    }

    /**
     * Rewrites the file passed to 'this' constructor so that the actual line
     * numbers match the recipe passed to 'this' constructor.
     * 
     * @return The formatted source code
     */
    public String reformatFile() throws IOException {
        List<LineNumberPosition> lineBrokenPositions = new ArrayList<>();
        List<String> brokenLines = breakLines(lineBrokenPositions);
        try (StringWriter sw = new StringWriter()) {
            emitFormatted(brokenLines, lineBrokenPositions, sw);
            return sw.toString();
        }
    }

    /**
     * Tells how short of room the last call to {@link #reformatFile()} was: the number of lines
     * which did not fit even after removing the blank ones, summed over the line number positions.
     */
    int getOverflow() {
        return _overflow;
    }

    /**
     * Processes {@link #_file}, breaking apart any lines on which multiple line-number markers
     * appear in different columns.
     * 
     * @return the list of broken lines
     */
    private List<String> breakLines(List<LineNumberPosition> o_LineBrokenPositions) throws IOException {
        int numLinesRead = 0;
        int lineOffset = 0;
        List<String> brokenLines = new ArrayList<>();

        try (BufferedReader r = createReader()) {
            for (int posIndex = 0; posIndex < _positions.size(); posIndex++) {
                LineNumberPosition pos = _positions.get(posIndex);
                o_LineBrokenPositions.add( new LineNumberPosition(
                        pos.getOriginalLine(), pos.getEmittedLine()+lineOffset, pos.getEmittedColumn()));

                // Copy the input file up to but not including the emitted line # in "pos".
                while (numLinesRead < pos.getEmittedLine() - 1) {
                    brokenLines.add(r.readLine());
                    numLinesRead++;
                }

                // Read the line that contains the next line number annotations, but don't write it yet.
                String line = r.readLine();
                numLinesRead++;

                // See if there are two original line annotations on the same emitted line.
                LineNumberPosition nextPos;
                int prevPartLen = 0;
                char[] indent = {};
                do {
                    nextPos = (posIndex < _positions.size() - 1) ? _positions.get(posIndex + 1) : null;
                    if ( nextPos != null
                        && nextPos.getEmittedLine() == pos.getEmittedLine()
                            && nextPos.getOriginalLine() > pos.getOriginalLine()) {
                        // Two different source line numbers on the same emitted line!
                        posIndex++;
                        lineOffset++;
                        String firstPart = line.substring(0, nextPos.getEmittedColumn() - prevPartLen - 1);
                        brokenLines.add(new String(indent) + firstPart);
                        prevPartLen += firstPart.length();
                        indent = new char[prevPartLen];
                        Arrays.fill(indent, ' ');
                        line = line.substring(firstPart.length(), line.length());

                        // Alter the position while adding it.
                        o_LineBrokenPositions.add( new LineNumberPosition(
                                nextPos.getOriginalLine(), nextPos.getEmittedLine()+lineOffset, nextPos.getEmittedColumn()));
                    } else {
                        nextPos = null;
                    }
                } while (nextPos != null);

                // Nothing special here-- just emit the line.
                brokenLines.add(new String(indent) + line);
            }

            // Copy out the remainder of the file.
            String line;
            while ((line = r.readLine()) != null) {
                brokenLines.add(line);
            }
        }
        return brokenLines;
    }

    protected abstract BufferedReader createReader() throws IOException;

    private void emitFormatted(List<String> brokenLines, List<LineNumberPosition> lineBrokenPositions, Writer writer) {
        final boolean stretch = _options.contains(LineNumberOption.STRETCHED);
        final List<SourceLine> source = scan(brokenLines);
        final List<OutputLine> output = new ArrayList<>(source.size());

        int consumed = 0;

        _overflow = 0;

        for (final LineNumberPosition pos : lineBrokenPositions) {
            final int anchorIndex = pos.getEmittedLine() - 1;

            if (anchorIndex < consumed || anchorIndex >= source.size()) {
                continue;
            }

            final List<OutputLine> segment = new ArrayList<>(anchorIndex - consumed + 1);

            while (consumed <= anchorIndex) {
                segment.add(new OutputLine(source.get(consumed++)));
            }

            segment.get(segment.size() - 1).lineNumber = pos.getOriginalLine();

            if (stretch) {
                fit(output, segment, pos.getOriginalLine());
            }
            else {
                output.addAll(segment);
            }
        }

        while (consumed < source.size()) {
            output.add(new OutputLine(source.get(consumed++)));
        }

        print(output, LineNumberPosition.computeMaxLineNumber(lineBrokenPositions), writer);
    }

    private static List<SourceLine> scan(final List<String> lines) {
        final List<SourceLine> result = new ArrayList<>(lines.size());
        SourceLine.State state = SourceLine.State.CODE;

        for (final String text : lines) {
            final SourceLine line = new SourceLine(text, state);
            result.add(line);
            state = line.endState();
        }

        return result;
    }

    /**
     * Appends a segment ending with a line whose position is known, spacing it out or squeezing it
     * together so that its last line ends up as close as possible to the wanted line number.
     */
    private void fit(final List<OutputLine> output, final List<OutputLine> segment, final int wantedLine) {
        int excess = output.size() + segment.size() - wantedLine;

        if (excess < 0) {
            pad(segment, -excess);
        }
        else {
            squeeze(output, segment, excess);
        }

        output.addAll(segment);
    }

    private static void pad(final List<OutputLine> segment, final int missing) {
        int gap = paddingIndex(segment);

        //
        // Never insert lines inside a text block.
        //
        while (gap > 0 && !segment.get(gap).source.startsInCode()) {
            gap--;
        }

        for (int i = 0; i < missing; i++) {
            segment.add(gap, new OutputLine(new SourceLine("", SourceLine.State.CODE)));
        }
    }

    private void squeeze(final List<OutputLine> output, final List<OutputLine> segment, final int excess) {
        //
        // Prefer removing blank lines to joining lines.  However, when keeping an override
        // annotation would cost the blank line which separates two members, it is more likely
        // that the annotation was not in the sources.
        //
        int remaining = excess - removeBlankLines(output, segment, excess, true);

        remaining -= removeOverrideAnnotations(segment, remaining);
        remaining -= removeBlankLines(output, segment, remaining, false);

        _overflow += Math.max(remaining, 0);

        remaining -= removeOptionalBraces(output, segment, remaining);

        joinLines(output, segment, remaining);
    }

    private static void joinLines(final List<OutputLine> output, final List<OutputLine> segment, final int excess) {
        int remaining = excess;

        for (int i = segment.size() - 1; remaining > 0 && i >= 0; i--) {
            final OutputLine previous = lineBefore(output, segment, i - 1);

            if (previous != null && previous.tryAppend(segment.get(i))) {
                segment.remove(i);
                remaining--;
            }
        }
    }

    /**
     * Removes blank lines from a segment, as far as lines are missing.
     *
     * @return the number of lines saved
     */
    private static int removeBlankLines(
        final List<OutputLine> output,
        final List<OutputLine> segment,
        final int excess,
        final boolean keepSeparators) {

        int saved = 0;
        int i = 0;

        while (saved < excess && i < segment.size() - 1) {
            if (segment.get(i).source.isBlank() && (!keepSeparators || !separatesOverridingMember(output, segment, i))) {
                segment.remove(i);
                saved++;
            }
            else {
                i++;
            }
        }

        return saved;
    }

    /**
     * Whether a blank line stands between the end of a member and the annotations of a method
     * which include an override annotation.
     */
    private static boolean separatesOverridingMember(
        final List<OutputLine> output,
        final List<OutputLine> segment,
        final int blank) {

        final OutputLine previous = lineBefore(output, segment, blank - 1);

        if (previous == null || !previous.trimmed().endsWith("}") && !previous.trimmed().endsWith(";")) {
            return false;
        }

        for (int i = blank + 1; i < segment.size() && segment.get(i).trimmed().startsWith("@"); i++) {
            if (isOverrideAnnotation(segment.get(i))) {
                return true;
            }
        }

        return false;
    }

    /**
     * Omits override annotations, which the decompiler adds wherever they are allowed, as far as
     * lines are missing.
     *
     * @return the number of lines saved
     */
    private static int removeOverrideAnnotations(final List<OutputLine> segment, final int excess) {
        int saved = 0;

        for (int i = segment.size() - 2; saved < excess && i >= 0; i--) {
            if (isOverrideAnnotation(segment.get(i))) {
                segment.remove(i);
                saved++;
            }
        }

        return saved;
    }

    private static boolean isOverrideAnnotation(final OutputLine line) {
        return line.source.startsInCode() && "@Override".equals(line.trimmed());
    }

    /**
     * Chooses where to insert the blank lines which move the last line of a segment down.  They go
     * above the signature of the method which starts there, otherwise at the last blank line.
     */
    private static int paddingIndex(final List<OutputLine> segment) {
        final int anchor = segment.size() - 1;
        int header = anchor - 1;

        if (header >= 0 && "{".equals(segment.get(header).trimmed())) {
            header--;
        }
        else if (header < 0 || !segment.get(header).trimmed().endsWith("{")) {
            header = -1;
        }

        if (header >= 0 && isMemberHeader(segment.get(header).trimmed())) {
            while (header > 0 && segment.get(header - 1).trimmed().startsWith("@")) {
                header--;
            }

            return header;
        }

        return lastBlankLine(segment, anchor);
    }

    /**
     * Returns the index of the last blank line before the given one, or that index if there is none.
     */
    private static int lastBlankLine(final List<OutputLine> segment, final int end) {
        int i = end - 1;

        while (i >= 0 && !(segment.get(i).source.isBlank() && segment.get(i).source.startsInCode())) {
            i--;
        }

        return i >= 0 ? i : end;
    }

    private static boolean isMemberHeader(final String line) {
        return line.indexOf('(') >= 0 &&
               !TYPE_HEADER.matcher(line).find() &&
               !CONTINUATION_HEADER.matcher(line).matches() &&
               !isOptionalBlockHeader(line.endsWith("{") ? line : line + " {");
    }

    /**
     * Omits the braces around single statements, as far as lines are missing.
     *
     * @return the number of lines saved
     */
    private static int removeOptionalBraces(final List<OutputLine> output, final List<OutputLine> segment, final int excess) {
        int saved = 0;
        int i = 0;

        while (saved < excess && i < segment.size() - 1) {
            if (closesOptionalBlock(output, segment, i)) {
                lineBefore(output, segment, i - 2).source.removeOpeningBrace();
                segment.remove(i);
                saved++;
            }
            else {
                i++;
            }
        }

        return saved;
    }

    /**
     * Whether a line closes a block around a single statement, which does not need its braces.
     */
    private static boolean closesOptionalBlock(final List<OutputLine> output, final List<OutputLine> segment, final int index) {
        final OutputLine closing = segment.get(index);

        if (closing.lineNumber != LineNumberPrintWriter.NO_LINE_NUMBER || !"}".equals(closing.trimmed())) {
            return false;
        }

        final OutputLine statement = lineBefore(output, segment, index - 1);
        final OutputLine header = lineBefore(output, segment, index - 2);

        if (statement == null || header == null || statement.joined ||
            !statement.source.startsInCode() || !header.source.startsInCode()) {

            return false;
        }

        final String body = statement.trimmed();

        return body.endsWith(";") && !isDeclaration(body) && isOptionalBlockHeader(header.trimmed());
    }

    /**
     * Whether the braces of the block a line opens may be omitted around a single simple statement.
     */
    private static boolean isOptionalBlockHeader(final String line) {
        if (!line.endsWith("{")) {
            return false;
        }

        String header = line.substring(line.startsWith("}") ? 1 : 0, line.length() - 1).trim();

        return "else".equals(header) || CONDITIONAL_HEADER.matcher(header).matches();
    }

    /**
     * Whether a statement may declare something, as such a statement may not be the body of one
     * which has no braces.
     */
    private static boolean isDeclaration(final String statement) {
        if (statement.startsWith("@")) {
            return true;
        }

        String text = statement.startsWith("final ") ? statement.substring("final ".length()).trim() : statement;

        if (JUMP.matcher(text).matches()) {
            return false;
        }

        String erased = ARRAY_BRACKETS.matcher(text).replaceAll("");

        while (!erased.equals(text)) {
            text = erased;
            erased = ARRAY_BRACKETS.matcher(TYPE_ARGUMENTS.matcher(text).replaceAll("")).replaceAll("");
        }

        return VARIABLE.matcher(text).matches();
    }

    /**
     * Returns a line relative to the start of a segment, looking back into the output for negative
     * indices.
     */
    private static OutputLine lineBefore(final List<OutputLine> output, final List<OutputLine> segment, final int index) {
        if (index >= 0) {
            return segment.get(index);
        }

        final int outputIndex = output.size() + index;

        return outputIndex >= 0 ? output.get(outputIndex) : null;
    }

    private void print(final List<OutputLine> output, final int maxLineNumber, final Writer writer) {
        try (LineNumberPrintWriter w = new LineNumberPrintWriter(maxLineNumber, writer)) {

            // Suppress all line numbers if we weren't asked to show them.
            if (!_options.contains(LineNumberOption.LEADING_COMMENTS)) {
                w.suppressLineNumbers();
            }

            for (final OutputLine line : output) {
                if (line.source.startsInCode()) {
                    w.println(line.lineNumber, line.source.text());
                }
                else {
                    // A line number comment would become part of a text block or end a block comment.
                    w.printUnnumbered(line.source.text());
                }
            }
        }
    }

    private static final class OutputLine {
        final SourceLine source;
        int lineNumber = LineNumberPrintWriter.NO_LINE_NUMBER;
        boolean joined;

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

            joined = true;

            if (lineNumber == LineNumberPrintWriter.NO_LINE_NUMBER) {
                lineNumber = next.lineNumber;
            }

            return true;
        }
    }

}
