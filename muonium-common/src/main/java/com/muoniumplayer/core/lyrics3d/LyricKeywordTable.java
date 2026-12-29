package com.muoniumplayer.core.lyrics3d;

import java.util.ArrayList;
import java.util.Comparator;

/** Immutable rules. The renderer and the atlas planner share the last parsed setting. */
final class LyricKeywordTable {
    private record Rule(String word, int rgb) {}
    static final LyricKeywordTable EMPTY = new LyricKeywordTable("", new Rule[0]);
    private static LyricKeywordTable last = EMPTY;
    private final String spec;
    private final Rule[] rules;

    private LyricKeywordTable(String spec, Rule[] rules) {
        this.spec = spec;
        this.rules = rules;
    }

    static LyricKeywordTable of(String spec) {
        if (spec == null || spec.isEmpty()) return EMPTY;
        LyricKeywordTable cached = last;
        if (spec.equals(cached.spec)) return cached;
        ArrayList<Rule> valid = new ArrayList<>(12);
        for (String item : spec.split(",")) {
            String part = item.trim();
            int colon = part.lastIndexOf(':');
            if (colon <= 0 || colon + 1 >= part.length()) continue;
            String word = part.substring(0, colon).trim();
            if (word.isEmpty()) continue;
            String hex = part.substring(colon + 1).trim();
            if (hex.startsWith("0x") || hex.startsWith("0X")) hex = hex.substring(2);
            try {
                valid.add(new Rule(word, Integer.parseInt(hex, 16) & 0xffffff));
            } catch (NumberFormatException ignored) {
                // Invalid colors do not consume one of the twelve slots.
            }
            if (valid.size() == 12) break;
        }
        valid.sort(Comparator.comparingInt((Rule rule) -> rule.word.length()).reversed());
        return last = new LyricKeywordTable(spec, valid.toArray(Rule[]::new));
    }

    int[] match(WorldLyricsState.SpawnedLine line) {
        if (rules.length == 0) return null;
        if (line.cachedKeywordSpecRef == spec && line.cachedKeywordResult != null) return line.cachedKeywordResult;
        StringBuilder flat = new StringBuilder();
        for (String row : line.lines) {
            for (int i = 0; i < row.length(); ++i) {
                char ch = row.charAt(i);
                if (!Character.isWhitespace(ch)) flat.append(ch);
            }
        }
        int[] result = match(flat.toString());
        line.cachedKeywordSpecRef = spec;
        line.cachedKeywordResult = result;
        return result;
    }

    /** Resolve by descending length, then leftmost start, then original rule order. */
    int[] match(String flat) {
        if (rules.length == 0) return null;
        int[] result = new int[flat.length()];
        for (int first = 0; first < rules.length;) {
            int length = rules[first].word.length();
            int end = first + 1;
            while (end < rules.length && rules[end].word.length() == length) ++end;
            for (int i = 0; i <= flat.length() - length; ++i) {
                if (result[i] != 0) continue;
                for (int r = first; r < end; ++r) {
                    Rule rule = rules[r];
                    if (!flat.startsWith(rule.word, i)) continue;
                    int j = i + 1;
                    while (j < i + length && result[j] == 0) ++j;
                    if (j == i + length) {
                        // Reserve a matched black keyword too. Strip the occupancy bit below.
                        java.util.Arrays.fill(result, i, j, 0x1000000 | rule.rgb);
                        i = j - 1;
                    }
                    break;
                }
            }
            first = end;
        }
        for (int i = 0; i < result.length; ++i) result[i] &= 0xffffff;
        return result;
    }
}
