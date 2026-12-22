/*
 * furrify-storage-service - Furrify Workspace Project
 * Copyright © 2026 FurrifyWS
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package ws.furrify.storage.service.book;

import ws.furrify.core.utils.TagNameNormalizer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Breaks a multi-word description tag into known tags, matching the longest phrase first and also
 * checking singular forms of the last word. Words that do not match stay in {@code unmatchedLeftovers},
 * except filler-only words like {@code "and"} or {@code "with"}. Names containing {@code '/'} are
 * never split into words by {@link #splitByKnownTags}; use {@link #findKnownSlashParts} to check each side instead.
 * <p>
 * Examples:
 * <ul>
 *     <li>{@code "magic potion spells"} (known: {@code "magic potion"}, {@code "spell"})
 *         &rarr; matched: {@code ["magic potion", "spell"]}, leftovers: {@code []}</li>
 *     <li>{@code "magic potion and spell"} (known: {@code "magic potion"}, {@code "spell"})
 *         &rarr; matched: {@code ["magic potion", "spell"]}, leftovers: {@code []} ({@code "and"} is dropped)</li>
 *     <li>{@code "mystery magic potion"} (known: {@code "magic potion"})
 *         &rarr; matched: {@code ["magic potion"]}, leftovers: {@code ["mystery"]}</li>
 *     <li>{@code "alice smith/bob jones"}
 *         &rarr; {@code splitByKnownTags} leaves it untouched; {@code findKnownSlashParts} checks {@code "alice smith"} and {@code "bob jones"}</li>
 * </ul>
 */
final class DescriptionTagSplitter {

    // Keeps the number of candidate lookups per name small.
    private static final int MAX_PHRASE_WORDS = 4;
    private static final Set<String> IGNORED_FILLER_WORDS = Set.of("and", "or", "with", "of", "the", "a", "an", "x", "n");

    record SplitResult(List<String> matchedTagNames, List<String> unmatchedLeftovers) {
    }

    private DescriptionTagSplitter() {
    }

    /**
     * Generates all consecutive word slices (up to {@link #MAX_PHRASE_WORDS} words) plus their singular-last-word
     * forms so the caller can look up which tags exist before calling {@link #splitByKnownTags}.
     * Returns an empty set for slash names (e.g. {@code "alice/bob"}).
     * <p>
     * Example: {@code "magic spells"} &rarr; {@code ["magic", "magic spells", "magic spell", "spells", "spell"]}.
     */
    static Set<String> candidateWordPhrases(String tagName) {
        if (tagName.indexOf('/') >= 0) {
            return Set.of();
        }
        String[] words = tagName.split(" ");
        Set<String> candidatePhrases = new LinkedHashSet<>();
        for (int startIndex = 0; startIndex < words.length; startIndex++) {
            for (int endIndex = startIndex + 1; endIndex <= Math.min(words.length, startIndex + MAX_PHRASE_WORDS); endIndex++) {
                addPhraseWithSingularLastWord(candidatePhrases, words, startIndex, endIndex);
            }
        }
        return candidatePhrases;
    }

    /**
     * Walks {@code tagName} left to right, greedily matching the longest known tag at each position and grouping
     * unmatched gaps into {@code unmatchedLeftovers} (skipping filler-only gaps).
     * Slash names or names with zero matches are returned untouched as a single leftover.
     */
    static SplitResult splitByKnownTags(String tagName, Set<String> knownTagNames) {
        if (tagName.indexOf('/') >= 0) {
            return new SplitResult(List.of(), List.of(tagName)); // Treat slash-joined names as a single tag.
        }
        String[] words = tagName.split(" ");
        List<String> matchedTagNames = new ArrayList<>();
        List<String> unmatchedLeftovers = new ArrayList<>();
        int unmatchedStartIndex = -1;
        int wordIndex = 0;
        while (wordIndex < words.length) {
            String longestMatch = findLongestKnownPhraseAt(words, wordIndex, knownTagNames);
            if (longestMatch == null) {
                if (unmatchedStartIndex < 0) unmatchedStartIndex = wordIndex;
                wordIndex++;
                continue;
            }
            addUnmatchedLeftoverIfNotIgnoredFiller(words, unmatchedStartIndex, wordIndex, unmatchedLeftovers);
            unmatchedStartIndex = -1;
            matchedTagNames.add(longestMatch);
            wordIndex += longestMatch.split(" ").length;
        }
        addUnmatchedLeftoverIfNotIgnoredFiller(words, unmatchedStartIndex, words.length, unmatchedLeftovers);
        return matchedTagNames.isEmpty()
                ? new SplitResult(List.of(), List.of(tagName))
                : new SplitResult(matchedTagNames, unmatchedLeftovers);
    }

    /**
     * Returns each side of a slash name (plus its singular-last-word form) so the caller can look up
     * which tags exist before calling {@link #findKnownSlashParts}.
     * <p>
     * Example: {@code "urban/adventures"} &rarr; {@code ["urban", "adventures", "adventure"]}.
     */
    static Set<String> candidateSlashParts(String tagName) {
        Set<String> candidateParts = new LinkedHashSet<>();
        for (String[] partWords : extractSlashPartWords(tagName)) {
            addPhraseWithSingularLastWord(candidateParts, partWords, 0, partWords.length);
        }
        return candidateParts;
    }

    /**
     * Returns known tags matching each whole side of a slash name (exact or singular-last-word form).
     * Unknown sides are skipped, and short slash codes like {@code "a/b/c"} are ignored.
     * <p>
     * Example: {@code "urban/adventures/mystery"} with known {@code ["urban", "adventure"]}
     * &rarr; {@code ["urban", "adventure"]}.
     */
    static List<String> findKnownSlashParts(String tagName, Set<String> knownTagNames) {
        List<String> matchedParts = new ArrayList<>();
        for (String[] partWords : extractSlashPartWords(tagName)) {
            String matched = findKnownTagOrSingularLastWord(partWords, 0, partWords.length, knownTagNames);
            if (matched != null) matchedParts.add(matched);
        }
        return matchedParts;
    }

    /**
     * Splits a slash name into trimmed word arrays per side.
     * Returns an empty list if there is no {@code '/'} or every side is 2 characters or shorter
     * (such as {@code "a/b/c"} or {@code "x/y"}), and drops 1-character sides.
     */
    private static List<String[]> extractSlashPartWords(String tagName) {
        String[] rawParts = tagName.split("/");
        if (rawParts.length < 2 || Arrays.stream(rawParts).allMatch(part -> part.strip().length() <= 2)) {
            return List.of(); // Ignore non-slash names and short slash codes like "a/b/c" or "x/y".
        }
        return Arrays.stream(rawParts)
                .map(String::strip)
                .filter(part -> part.length() > 1)
                .map(part -> part.split(" "))
                .toList();
    }

    /**
     * Checks phrases starting at {@code startIndex} from longest ({@link #MAX_PHRASE_WORDS} words)
     * down to 1 word and returns the first known tag match, or {@code null} if none match.
     */
    private static String findLongestKnownPhraseAt(String[] words, int startIndex, Set<String> knownTagNames) {
        for (int endIndex = Math.min(words.length, startIndex + MAX_PHRASE_WORDS); endIndex > startIndex; endIndex--) {
            String matched = findKnownTagOrSingularLastWord(words, startIndex, endIndex, knownTagNames);
            if (matched != null) return matched;
        }
        return null;
    }

    /**
     * Adds {@code words[startIndex..endIndex)} to {@code unmatchedLeftovers}, unless the slice is empty
     * or every word is in {@link #IGNORED_FILLER_WORDS}.
     * <p>
     * For example, {@code "and"} alone is skipped, while {@code "and mystery"} is kept.
     */
    private static void addUnmatchedLeftoverIfNotIgnoredFiller(String[] words, int startIndex, int endIndex, List<String> unmatchedLeftovers) {
        if (startIndex < 0 || startIndex >= endIndex) return;
        String[] spanWords = Arrays.copyOfRange(words, startIndex, endIndex);
        if (!Arrays.stream(spanWords).allMatch(IGNORED_FILLER_WORDS::contains)) {
            unmatchedLeftovers.add(String.join(" ", spanWords));
        }
    }

    /**
     * Adds {@code words[startIndex..endIndex)} to {@code target}, both as written and with the last word
     * singularized (for example, {@code "magic spells"} and {@code "magic spell"}).
     */
    private static void addPhraseWithSingularLastWord(Set<String> target, String[] words, int startIndex, int endIndex) {
        String[] phraseWords = Arrays.copyOfRange(words, startIndex, endIndex);
        target.add(String.join(" ", phraseWords));
        phraseWords[phraseWords.length - 1] = TagNameNormalizer.singular(phraseWords[phraseWords.length - 1]);
        target.add(String.join(" ", phraseWords));
    }

    /**
     * Returns {@code words[startIndex..endIndex)} if it exists in {@code knownTagNames}, otherwise tries
     * the same phrase with the last word singularized; returns {@code null} if neither matches.
     */
    private static String findKnownTagOrSingularLastWord(String[] words, int startIndex, int endIndex, Set<String> knownTagNames) {
        String[] phraseWords = Arrays.copyOfRange(words, startIndex, endIndex);
        String exact = String.join(" ", phraseWords);
        if (knownTagNames.contains(exact)) return exact;
        phraseWords[phraseWords.length - 1] = TagNameNormalizer.singular(phraseWords[phraseWords.length - 1]);
        String singular = String.join(" ", phraseWords);
        return knownTagNames.contains(singular) ? singular : null;
    }
}
