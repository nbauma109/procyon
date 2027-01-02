/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by Claude Sonnet 5.6
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 * Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
 */

package com.strobel.decompiler.modern;

import java.util.*;

/** The emitter writes every external type fully qualified. Replace a
 * qualification by an import only where the simple name cannot mean anything
 * else: it occurs nowhere in the unit except in that qualified name, and no
 * supertype contributes a member type of that name. */
final class ImportShortener {
    private static final class Token {
        final String text;
        final int start, end;
        Token(final String text, final int start, final int end) {
            this.text = text;
            this.start = start;
            this.end = end;
        }
    }

    private ImportShortener() {}

    /** @param candidates qualified names of referenced top level classes
     *  @param hidden simple names which member types may already claim
     *  @param implicit qualified names which need no import declaration */
    static String shorten(final String source, final Collection<String> candidates, final Set<String> hidden,
                          final Set<String> implicit) {
        final Map<String, List<String>> bySimpleName = new TreeMap<>();
        for (final String candidate : new TreeSet<>(candidates))
            bySimpleName.computeIfAbsent(candidate.substring(candidate.lastIndexOf('.') + 1), k -> new ArrayList<>())
                .add(candidate);
        final List<Token> tokens = tokens(source);
        final Set<String> imports = new TreeSet<>();
        /* start -> end of each removed qualification */
        final NavigableMap<Integer, Integer> removed = new TreeMap<>();
        for (final Map.Entry<String, List<String>> entry : bySimpleName.entrySet()) {
            final String simple = entry.getKey();
            if (entry.getValue().size() != 1 || hidden.contains(simple)) continue;
            final String qualified = entry.getValue().get(0);
            final String[] parts = qualified.split("\\.");
            final List<int[]> found = new ArrayList<>();
            boolean ambiguous = false;
            for (int i = 0; i < tokens.size() && !ambiguous; i++) {
                if (!simple.equals(tokens.get(i).text)) continue;
                final int first = i - 2 * (parts.length - 1);
                boolean match = first >= 0 && (first == 0 || !".".equals(tokens.get(first - 1).text));
                for (int p = 0; match && p < parts.length - 1; p++)
                    match = parts[p].equals(tokens.get(first + 2 * p).text) &&
                        ".".equals(tokens.get(first + 2 * p + 1).text);
                if (match) found.add(new int[]{tokens.get(first).start, tokens.get(i).start});
                else ambiguous = true;
            }
            if (ambiguous || found.isEmpty()) continue;
            for (final int[] range : found) removed.put(range[0], range[1]);
            if (!implicit.contains(qualified)) imports.add(qualified);
        }
        final StringBuilder out = new StringBuilder(source);
        for (final Map.Entry<Integer, Integer> range : removed.descendingMap().entrySet())
            out.delete(range.getKey(), range.getValue());
        if (!imports.isEmpty()) {
            final StringBuilder declarations = new StringBuilder();
            for (final String name : imports) declarations.append("import ").append(name).append(";\n");
            final int at = out.indexOf("package ") == 0 ? out.indexOf("\n\n") + 2 : 0;
            out.insert(at, declarations.append('\n'));
        }
        return out.toString();
    }

    private static final Set<String> BEFORE_TYPE = new HashSet<>(Arrays.asList(
        "new", "enum", "class", "interface", "record", "extends", "implements", "throws", "return",
        "static", "final", "public", "private", "protected", "abstract", "instanceof", "case", "throw", "else"));

    /** Remove {@code Top.} before the member types, inside the body of Top. A
     * name which some declaration may also give a variable keeps it. */
    static String unqualifyMembers(final String source, final String top, final Set<String> members) {
        final List<Token> tokens = tokens(source);
        final Set<String> safe = new HashSet<>(members);
        for (int i = 1; i + 1 < tokens.size(); i++) {
            final String previous = tokens.get(i - 1).text, next = tokens.get(i + 1).text;
            // "Type name =", "Type[] name;" and the like declare a variable.
            if ((Character.isJavaIdentifierStart(previous.charAt(0)) && !BEFORE_TYPE.contains(previous) ||
                "]".equals(previous) || ">".equals(previous)) && "=;,):".contains(next))
                safe.remove(tokens.get(i).text);
        }
        int body = 0;
        while (body < tokens.size() && !"{".equals(tokens.get(body).text)) body++;
        final StringBuilder out = new StringBuilder(source);
        for (int i = tokens.size() - 3; i > body; i--)
            if (top.equals(tokens.get(i).text) && ".".equals(tokens.get(i + 1).text) &&
                !".".equals(tokens.get(i - 1).text) && safe.contains(tokens.get(i + 2).text))
                out.delete(tokens.get(i).start, tokens.get(i + 2).start);
        return out.toString();
    }

    /** Identifiers and punctuation, without comments and literals. */
    private static List<Token> tokens(final String source) {
        final List<Token> result = new ArrayList<>();
        final int length = source.length();
        for (int i = 0; i < length;) {
            final char c = source.charAt(i);
            if (source.startsWith("//", i)) {
                while (i < length && source.charAt(i) != '\n') i++;
            }
            else if (source.startsWith("/*", i)) {
                final int end = source.indexOf("*/", i + 2);
                i = end < 0 ? length : end + 2;
            }
            else if (c == '"' || c == '\'') {
                for (i++; i < length && source.charAt(i) != c; i++)
                    if (source.charAt(i) == '\\') i++;
                i++;
            }
            else if (Character.isJavaIdentifierStart(c)) {
                final int start = i;
                while (i < length && Character.isJavaIdentifierPart(source.charAt(i))) i++;
                result.add(new Token(source.substring(start, i), start, i));
            }
            else {
                if (!Character.isWhitespace(c)) result.add(new Token(String.valueOf(c), i, i + 1));
                i++;
            }
        }
        return result;
    }
}
