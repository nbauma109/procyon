/*
 * LineStretcher.java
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
import com.strobel.decompiler.languages.java.BraceEnforcement;
import com.strobel.decompiler.languages.java.JavaFormattingOptions;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Moves the lines whose original numbers are known as close to those numbers as is worth it.
 * <p>
 * The source is cut into segments, each ending with a line of known position, called its anchor.  A
 * segment may be made longer with blank lines, which costs nothing, or shorter with edits, each of
 * which saves one line at a price.  Leaving an anchor away from its line has a price too.  As in the
 * line breaking of Knuth and Plass, the cheapest way through the whole file is found by dynamic
 * programming, the state being the drift of the last anchor: the number of lines it is below its
 * original line, or above it if negative.
 * <p>
 * Line numbers come before formatting preferences: any edit may undo one if that brings anchors to
 * their lines.  Preferences only make the edits which go against them dearer, so that others are
 * tried first.
 */
final class LineStretcher {

    /** The price of an anchor which is not on its line, whatever the distance. */
    static final int MISSED_ANCHOR = 200;

    /** The price of each line between an anchor and its original line. */
    static final int DRIFT = 16;

    /**
     * Beyond this distance a line costs only {@link #DISTANT_DRIFT}, so that a stray anchor cannot ruin
     * the others, while a whole group of distant anchors still gets pulled closer.
     */
    static final int NEAR_DRIFT = 40;

    static final int DISTANT_DRIFT = 2;

    static final int BLANK_LINE = 1;
    static final int OPENING_BRACE_JOINED = 3;
    /** An {@code else}, {@code catch}, {@code finally} or {@code while} moved up to the brace before it. */
    static final int CONTINUATION_JOINED = 3;
    static final int OVERRIDE_ANNOTATION = 4;
    static final int SEPARATING_BLANK_LINE = 6;
    static final int OPTIONAL_BRACES = 7;
    static final int CLOSING_BRACE_JOINED = 8;
    static final int AFTER_BRACE_JOINED = 10;
    static final int STATEMENTS_JOINED = 12;
    static final int COMMENT_REWRITTEN = 14;
    /** Added to the price of moving up a keyword which was asked to be on a new line. */
    static final int AGAINST_PLACEMENT = 2;
    /** The price of dropping braces which were asked to be added: more than joining statements. */
    static final int ENFORCED_BRACES = 13;

    /** How far above its line an anchor may be left, to make room for what follows. */
    private static final int MAXIMUM_ADVANCE = 12;

    /** Bounds the work spent on code which cannot get anywhere near its original lines. */
    private static final int MAXIMUM_STATES = 128;

    private enum Kind {
        REMOVE,
        DROP_BRACES,
        JOIN
    }

    /** The one way a line may be saved. */
    private static final class Edit {
        final int line;
        final Kind kind;
        final int cost;

        Edit(final int line, final Kind kind, final int cost) {
            this.line = line;
            this.kind = kind;
            this.cost = cost;
        }
    }

    private static final class Segment {
        final int start;
        final int end;
        final int wantedLine;
        /** The possible edits, cheapest first. */
        final List<Edit> edits = new ArrayList<>();

        Segment(final int start, final int end, final int wantedLine) {
            this.start = start;
            this.end = end;
            this.wantedLine = wantedLine;
        }

        int length() {
            return end - start + 1;
        }
    }

    /** The cheapest way found to leave an anchor with a given drift. */
    private static final class State {
        final int drift;
        final long cost;
        final int saved;
        final int padding;
        final State previous;

        State(final int drift, final long cost, final int saved, final int padding, final State previous) {
            this.drift = drift;
            this.cost = cost;
            this.saved = saved;
            this.padding = padding;
            this.previous = previous;
        }
    }

    private final List<SourceLine> _source;
    private final List<Segment> _segments = new ArrayList<>();
    private final boolean[] _isAnchor;
    private final JavaFormattingOptions _preferences;
    private long _cost;
    private int _overflow;

    LineStretcher(
        final List<SourceLine> source,
        final List<LineNumberPosition> positions,
        final JavaFormattingOptions preferences) {

        _source = source;
        _preferences = preferences;
        _isAnchor = new boolean[source.size()];

        int start = 0;

        for (final LineNumberPosition position : positions) {
            final int anchor = position.getEmittedLine() - 1;

            if (anchor >= start && anchor < source.size()) {
                _segments.add(new Segment(start, anchor, position.getOriginalLine()));
                _isAnchor[anchor] = true;
                start = anchor + 1;
            }
        }
    }

    /**
     * The price of the last layout.
     */
    long getCost() {
        return _cost;
    }

    /**
     * The price of laying out the code which has the given original line numbers, as if the code
     * before each run of it had ended on its line.  Unlike a share of {@link #getCost()}, it does
     * not depend on how the rest of the file fares.  Only meaningful after {@link #stretch()}.
     */
    long getCost(final Set<Integer> originalLines) {
        long cost = 0;
        int start = 0;

        while (start < _segments.size()) {
            int end = start;

            while (end < _segments.size() && originalLines.contains(_segments.get(end).wantedLine)) {
                end++;
            }

            if (end > start) {
                final int precedingLine = start == 0 ? 0 : _segments.get(start - 1).wantedLine;

                cost += cheapest(finalStates(_segments.subList(start, end), precedingLine)).cost;
            }

            start = end + 1;
        }

        return cost;
    }

    /**
     * Tells how far the last layout is from what blank lines alone can achieve: the number of
     * joined lines, dropped braces and anchors below their lines.
     */
    int getOverflow() {
        return _overflow;
    }

    /**
     * Lays out the source, returning the lines to print.
     */
    List<OutputLine> stretch() {
        for (final Segment segment : _segments) {
            collectEdits(segment);
        }

        final State[] path = cheapestPath();

        return apply(path);
    }

    // <editor-fold defaultstate="collapsed" desc="Edits">

    private void collectEdits(final Segment segment) {
        for (int i = segment.start; i <= segment.end; i++) {
            final Edit edit = cheapestEdit(i);

            if (edit != null) {
                segment.edits.add(edit);
            }
        }

        //
        // Among equals, remove from the top of a segment and join from its bottom.
        //
        Collections.sort(
            segment.edits,
            Comparator.<Edit>comparingInt(e -> e.cost)
                      .thenComparingInt(e -> e.kind == Kind.JOIN ? -e.line : e.line)
        );
    }

    private Edit cheapestEdit(final int index) {
        final SourceLine line = _source.get(index);

        if (!_isAnchor[index]) {
            if (line.isBlank()) {
                return new Edit(index, Kind.REMOVE, separatesMembers(index) ? SEPARATING_BLANK_LINE : BLANK_LINE);
            }

            if (isOverrideAnnotation(index)) {
                return new Edit(index, Kind.REMOVE, OVERRIDE_ANNOTATION);
            }
        }

        final int join = joinCost(index);

        if (closesOptionalBlock(index)) {
            final int drop = bracesCost(trimmed(headerLine(index)));

            if (join < 0 || drop < join) {
                return new Edit(index, Kind.DROP_BRACES, drop);
            }
        }

        return join < 0 ? null : new Edit(index, Kind.JOIN, join);
    }

    /**
     * Returns the price of appending a line to the one before it, or a negative number if that is
     * not possible.
     */
    private int joinCost(final int index) {
        boolean rewritesComment = false;

        //
        // The line may end up behind any of those before it which can be removed.
        //
        for (int i = index - 1; i >= 0; i--) {
            final SourceLine previous = _source.get(i);

            if (!previous.canBeFollowed()) {
                return -1;
            }

            rewritesComment |= previous.endsWithLineComment();

            if (!previous.isBlank() && !isOverrideAnnotation(i)) {
                return rewritesComment ? COMMENT_REWRITTEN : joinCost(trimmed(index), trimmed(i));
            }
        }

        return -1;
    }

    private int joinCost(final String line, final String previous) {
        if ("{".equals(line)) {
            return OPENING_BRACE_JOINED;
        }

        if (previous.endsWith("}") && JavaLines.isContinuation(line)) {
            return askedOnNewLine(line) ? CONTINUATION_JOINED + AGAINST_PLACEMENT : CONTINUATION_JOINED;
        }

        if (line.startsWith("}")) {
            return CLOSING_BRACE_JOINED;
        }

        return previous.endsWith("{") ? AFTER_BRACE_JOINED : STATEMENTS_JOINED;
    }

    private boolean askedOnNewLine(final String continuation) {
        if (_preferences == null) {
            return false;
        }

        if (continuation.startsWith("else if")) {
            return _preferences.PlaceElseIfOnNewLine || _preferences.PlaceElseOnNewLine;
        }

        if (continuation.startsWith("else")) {
            return _preferences.PlaceElseOnNewLine;
        }

        if (continuation.startsWith("catch")) {
            return _preferences.PlaceCatchOnNewLine;
        }

        if (continuation.startsWith("finally")) {
            return _preferences.PlaceFinallyOnNewLine;
        }

        return _preferences.PlaceWhileOnNewLine;
    }

    private int bracesCost(final String header) {
        return _preferences != null && enforcement(header) == BraceEnforcement.AddBraces ? ENFORCED_BRACES
                                                                                         : OPTIONAL_BRACES;
    }

    private BraceEnforcement enforcement(final String header) {
        if (header.contains("else") || header.startsWith("if")) {
            return _preferences.IfElseBraceEnforcement;
        }

        if (header.startsWith("while")) {
            return _preferences.WhileBraceEnforcement;
        }

        //
        // Only the header of a for-each loop has no semicolons.
        //
        return header.indexOf(';') < 0 ? _preferences.ForEachBraceEnforcement
                                       : _preferences.ForBraceEnforcement;
    }

    private boolean isOverrideAnnotation(final int index) {
        return _source.get(index).startsInCode() && "@Override".equals(trimmed(index));
    }

    /**
     * Whether a blank line stands between the end of a member and the beginning of another.
     */
    private boolean separatesMembers(final int blank) {
        if (blank == 0 || !trimmed(blank - 1).endsWith("}") && !trimmed(blank - 1).endsWith(";")) {
            return false;
        }

        int next = blank + 1;

        while (next < _source.size() && trimmed(next).startsWith("@")) {
            next++;
        }

        if (next >= _source.size()) {
            return false;
        }

        final String header = trimmed(next);

        return next > blank + 1 ||
               JavaLines.isTypeHeader(header) ||
               opensBlock(next) && JavaLines.isMethodHeader(header);
    }

    private boolean opensBlock(final int index) {
        return trimmed(index).endsWith("{") ||
               index + 1 < _source.size() && "{".equals(trimmed(index + 1));
    }

    /**
     * Whether a line closes a block around a single statement, which does not need its braces.
     */
    private boolean closesOptionalBlock(final int index) {
        if (index < 2 || _isAnchor[index] || !"}".equals(trimmed(index))) {
            return false;
        }

        final String body = trimmed(index - 1);
        final int header = headerLine(index);

        if (header < 0 || !JavaLines.canStandWithoutBraces(body)) {
            return false;
        }

        final String text = trimmed(header);

        return _source.get(index - 1).startsInCode() &&
               _source.get(header).startsInCode() &&
               _source.get(braceLine(index)).startsInCode() &&
               JavaLines.isOptionalBlockHeader(header == braceLine(index) ? text : text + " {");
    }

    /**
     * Returns the line with the brace opening the block around a single statement which the given
     * line closes.
     */
    private static int braceLine(final int closing) {
        return closing - 2;
    }

    /**
     * Returns the line with the header of that block, which comes before the brace if the latter is
     * on a line of its own, or a negative number if there is none.
     */
    private int headerLine(final int closing) {
        final int brace = braceLine(closing);

        return "{".equals(trimmed(brace)) ? brace - 1 : brace;
    }

    private String trimmed(final int index) {
        return _source.get(index).text().trim();
    }

    // </editor-fold>

    // <editor-fold defaultstate="collapsed" desc="Dynamic Programming">

    /**
     * Returns the state chosen after each segment.
     */
    private State[] cheapestPath() {
        final State[] path = new State[_segments.size()];
        State best = cheapest(finalStates(_segments, 0));

        for (int i = path.length - 1; i >= 0; i--) {
            path[i] = best;
            best = best.previous;
        }

        return path;
    }

    /**
     * Returns the states worth keeping after laying out consecutive segments, the code before which
     * ends on the given line.
     */
    private static List<State> finalStates(final List<Segment> segments, final int precedingLine) {
        List<State> states = Collections.singletonList(new State(0, 0, 0, 0, null));
        int wantedLine = precedingLine;

        for (final Segment segment : segments) {
            final Map<Integer, State> next = new TreeMap<>();

            for (final State state : states) {
                //
                // The drift of the anchor of this segment if its lines are left as they are.
                //
                final int drift = state.drift + wantedLine + segment.length() - segment.wantedLine;

                offer(next, drift, state.cost, 0, 0, state);
                squeeze(next, segment, drift, state);
                pad(next, drift, state);
            }

            states = worthKeeping(next);
            wantedLine = segment.wantedLine;
        }

        return states;
    }

    private static State cheapest(final List<State> states) {
        State best = states.get(0);

        for (final State state : states) {
            if (state.cost < best.cost) {
                best = state;
            }
        }

        return best;
    }

    private static void squeeze(final Map<Integer, State> states, final Segment segment, final int drift, final State previous) {
        long cost = previous.cost;

        for (int saved = 1; saved <= segment.edits.size() && drift - saved >= -MAXIMUM_ADVANCE; saved++) {
            cost += segment.edits.get(saved - 1).cost;
            offer(states, drift - saved, cost, saved, 0, previous);
        }
    }

    private static void pad(final Map<Integer, State> states, final int drift, final State previous) {
        for (int padded = Math.max(drift + 1, -MAXIMUM_ADVANCE); padded <= 0; padded++) {
            offer(states, padded, previous.cost, 0, padded - drift, previous);
        }
    }

    private static void offer(
        final Map<Integer, State> states,
        final int drift,
        final long editCost,
        final int saved,
        final int padding,
        final State previous) {

        final long cost = editCost + driftCost(drift);
        final State known = states.get(drift);

        if (known == null || cost < known.cost) {
            states.put(drift, new State(drift, cost, saved, padding, previous));
        }
    }

    private static int driftCost(final int drift) {
        if (drift == 0) {
            return 0;
        }

        final int distance = Math.abs(drift);

        return MISSED_ANCHOR +
               DRIFT * Math.min(distance, NEAR_DRIFT) +
               DISTANT_DRIFT * Math.max(distance - NEAR_DRIFT, 0);
    }

    /**
     * Drops the states which cannot lead to the cheapest layout.  Since blank lines are free, any
     * layout reachable from a state is reachable from one which has less drift, so a state is only
     * of interest if it is cheaper than all of those.
     */
    private static List<State> worthKeeping(final Map<Integer, State> states) {
        final List<State> result = new ArrayList<>();
        long cheapest = Long.MAX_VALUE;

        for (final State state : states.values()) {
            if (state.cost < cheapest) {
                result.add(state);
                cheapest = state.cost;
            }
        }

        //
        // The states with the least drift are the most expensive ones.
        //
        return result.size() <= MAXIMUM_STATES ? result
                                               : result.subList(result.size() - MAXIMUM_STATES, result.size());
    }

    // </editor-fold>

    // <editor-fold defaultstate="collapsed" desc="Layout">

    private Kind[] chooseEdits(final State[] path) {
        final Kind[] chosen = new Kind[_source.size()];

        _cost = path.length == 0 ? 0 : path[path.length - 1].cost;
        _overflow = 0;

        for (int i = 0; i < path.length; i++) {
            for (final Edit edit : _segments.get(i).edits.subList(0, path[i].saved)) {
                chosen[edit.line] = edit.kind;
            }

            if (path[i].drift > 0) {
                _overflow++;
            }
        }

        return chosen;
    }

    /**
     * Braces have to go before any line is appended to the headers which open them.
     */
    private void dropBraces(final Kind[] chosen) {
        for (int i = 0; i < chosen.length; i++) {
            if (chosen[i] == Kind.DROP_BRACES) {
                final int brace = braceLine(i);

                _source.get(brace).removeOpeningBrace();
                _overflow++;

                //
                // Moving up a brace which had its own line now amounts to removing that line.
                //
                if (chosen[brace] == Kind.JOIN && _source.get(brace).isBlank()) {
                    chosen[brace] = Kind.REMOVE;
                }
            }
        }
    }

    private List<OutputLine> apply(final State[] path) {
        final Kind[] chosen = chooseEdits(path);

        dropBraces(chosen);

        final List<OutputLine> output = new ArrayList<>(_source.size());
        int consumed = 0;

        for (int i = 0; i < path.length; i++) {
            final Segment segment = _segments.get(i);
            final List<OutputLine> lines = new ArrayList<>(segment.length());

            for (; consumed <= segment.end; consumed++) {
                if (chosen[consumed] == null || chosen[consumed] == Kind.JOIN) {
                    lines.add(new OutputLine(_source.get(consumed)));
                }
            }

            lines.get(lines.size() - 1).lineNumber = segment.wantedLine;
            join(output, lines, chosen, segment);
            pad(lines, path[i].padding);
            output.addAll(lines);
        }

        while (consumed < _source.size()) {
            output.add(new OutputLine(_source.get(consumed++)));
        }

        return output;
    }

    private void join(
        final List<OutputLine> output,
        final List<OutputLine> lines,
        final Kind[] chosen,
        final Segment segment) {

        int i = lines.size() - 1;

        for (int source = segment.end; source >= segment.start; source--) {
            if (chosen[source] == null) {
                i--;
            }
            else if (chosen[source] == Kind.JOIN) {
                final OutputLine previous = i > 0 ? lines.get(i - 1) : last(output);

                if (previous != null && previous.tryAppend(lines.get(i))) {
                    lines.remove(i);
                    _overflow++;
                }

                i--;
            }
        }
    }

    private static OutputLine last(final List<OutputLine> lines) {
        return lines.isEmpty() ? null : lines.get(lines.size() - 1);
    }

    private static void pad(final List<OutputLine> lines, final int missing) {
        if (missing <= 0) {
            return;
        }

        int gap = paddingIndex(lines);

        //
        // Never insert lines inside a text block.
        //
        while (gap > 0 && !lines.get(gap).source.startsInCode()) {
            gap--;
        }

        for (int i = 0; i < missing; i++) {
            lines.add(gap, new OutputLine(new SourceLine("", SourceLine.State.CODE)));
        }
    }

    /**
     * Chooses where to insert the blank lines which move the last line of a segment down.  They go
     * above the signature of the method which starts there, otherwise at the last blank line.
     */
    private static int paddingIndex(final List<OutputLine> lines) {
        final int anchor = lines.size() - 1;
        int header = anchor - 1;

        if (header >= 0 && "{".equals(lines.get(header).trimmed())) {
            header--;
        }
        else if (header < 0 || !lines.get(header).trimmed().endsWith("{")) {
            header = -1;
        }

        if (header >= 0 && JavaLines.isMethodHeader(lines.get(header).trimmed())) {
            while (header > 0 && lines.get(header - 1).trimmed().startsWith("@")) {
                header--;
            }

            return header;
        }

        int blank = anchor - 1;

        while (blank >= 0 && !(lines.get(blank).source.isBlank() && lines.get(blank).source.startsInCode())) {
            blank--;
        }

        return blank >= 0 ? blank : anchor;
    }

    // </editor-fold>
}
