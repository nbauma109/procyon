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
import com.strobel.decompiler.languages.java.JavaFormattingOptions;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

public abstract class AbstractLineNumberFormatter {

    private final List<LineNumberPosition> _positions;
    private final EnumSet<LineNumberOption> _options;
    private int _overflow;
    private LineStretcher _stretcher;
    private JavaFormattingOptions _preferences;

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
     * States the formatting preferences of the code, which stretching goes against only as a last
     * resort.
     */
    void setPreferences(final JavaFormattingOptions preferences) {
        _preferences = preferences;
    }

    /**
     * Tells how short of room the last call to {@link #reformatFile()} was: the number of joined
     * lines, dropped braces and lines of known number left below it.
     */
    int getOverflow() {
        return _overflow;
    }

    /**
     * The price of the compromises made by the last call to {@link #reformatFile()}, for comparing
     * layouts of the same code.
     */
    long getCost() {
        return _stretcher == null ? 0 : _stretcher.getCost();
    }

    /**
     * The price of stretching the code which has the given original line numbers, whatever the rest
     * of the file costs.
     */
    long getCost(final Set<Integer> originalLines) {
        return _stretcher == null ? 0 : _stretcher.getCost(originalLines);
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
        final List<SourceLine> source = scan(brokenLines);
        final List<OutputLine> output;

        _overflow = 0;
        _stretcher = null;

        if (_options.contains(LineNumberOption.STRETCHED)) {
            _stretcher = new LineStretcher(source, lineBrokenPositions, _preferences);
            output = _stretcher.stretch();
            _overflow = _stretcher.getOverflow();
        }
        else {
            output = number(source, lineBrokenPositions);
        }

        print(output, LineNumberPosition.computeMaxLineNumber(lineBrokenPositions), writer);
    }

    /**
     * Gives the lines of known position their original numbers, leaving the layout alone.
     */
    private static List<OutputLine> number(final List<SourceLine> source, final List<LineNumberPosition> positions) {
        final List<OutputLine> output = new ArrayList<>(source.size());

        for (final SourceLine line : source) {
            output.add(new OutputLine(line));
        }

        int consumed = 0;

        for (final LineNumberPosition pos : positions) {
            final int anchorIndex = pos.getEmittedLine() - 1;

            if (anchorIndex >= consumed && anchorIndex < source.size()) {
                output.get(anchorIndex).lineNumber = pos.getOriginalLine();
                consumed = anchorIndex + 1;
            }
        }

        return output;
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

}
