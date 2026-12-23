/*
 * furrify-worker-service - Furrify Workspace Project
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
package ws.furrify.worker.dedupe;

import ws.furrify.core.utils.TagNameNormalizer;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/** String and embedding similarity helpers for normalized lowercase tag names ({@code TagNameNormalizer}). */
public final class TagNameSimilarity {

    private TagNameSimilarity() {
    }

    /** Returns the max of edit-distance ratio and singularized word overlap, in [0, 1]. */
    public static double spellingSimilarity(String a, String b) {
        if (a.equals(b)) {
            return 1;
        }
        double edit = 1 - (double) levenshtein(a, b) / Math.max(a.length(), b.length());
        return Math.max(edit, wordOverlap(a, b));
    }

    /** Jaccard similarity over singularized words. */
    static double wordOverlap(String a, String b) {
        Set<String> wordsA = singularWords(a);
        Set<String> wordsB = singularWords(b);
        long common = wordsA.stream().filter(wordsB::contains).count();
        int all = wordsA.size() + wordsB.size() - (int) common;
        return all == 0 ? 0 : (double) common / all;
    }

    /** Returns 1 if {@code a} strictly contains all words of {@code b}, -1 if {@code b} contains {@code a}, or 0 otherwise. */
    public static int compareWordContainment(String a, String b) {
        Set<String> wordsA = singularWords(a);
        Set<String> wordsB = singularWords(b);
        if (wordsA.size() > wordsB.size() && wordsA.containsAll(wordsB)) return 1;
        if (wordsB.size() > wordsA.size() && wordsB.containsAll(wordsA)) return -1;
        return 0;
    }

    /** Ignores spacing, hyphens, plurals, and ordering of "/" or " x " parts. */
    public static boolean hasSameCanonicalSpelling(String a, String b) {
        return canonicalSpelling(a).equals(canonicalSpelling(b));
    }

    /** True when both names are slash- or " x "-separated values with different part counts. */
    public static boolean pairingSizesDiffer(String a, String b) {
        int partsA = splitPairingParts(a).length;
        int partsB = splitPairingParts(b).length;
        return partsA > 1 && partsB > 1 && partsA != partsB;
    }

    private static String[] splitPairingParts(String name) {
        return name.toLowerCase(java.util.Locale.ROOT).split("\\s*/\\s*|\\s+x\\s+");
    }

    private static String canonicalSpelling(String name) {
        return Arrays.stream(splitPairingParts(name))
                .map(part -> TagNameNormalizer.singular(Arrays.stream(part.split("[\\s\\-_]+"))
                        .filter(word -> !word.isEmpty())
                        .map(TagNameNormalizer::singular)
                        .collect(Collectors.joining())))
                .sorted()
                .collect(Collectors.joining("/"));
    }

    public static boolean numbersDiffer(String a, String b) {
        return !extractNumberTokens(a).equals(extractNumberTokens(b));
    }

    private static Set<String> extractNumberTokens(String name) {
        return Arrays.stream(name.split(" ")).filter(word -> word.chars().anyMatch(Character::isDigit)).collect(Collectors.toSet());
    }

    private static Set<String> singularWords(String name) {
        return Arrays.stream(name.split(" ")).filter(word -> !word.isEmpty()).map(TagNameNormalizer::singular).collect(Collectors.toSet());
    }

    static int levenshtein(String a, String b) {
        int[] previous = new int[b.length() + 1];
        int[] current = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) previous[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            current[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                current[j] = Math.min(Math.min(current[j - 1] + 1, previous[j] + 1), previous[j - 1] + cost);
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[b.length()];
    }

    public static double cosineSimilarity(float[] a, float[] b) {
        double dot = 0, normA = 0, normB = 0;
        for (int i = 0; i < Math.min(a.length, b.length); i++) {
            dot += a[i] * b[i];
            normA += a[i] * a[i];
            normB += b[i] * b[i];
        }
        if (normA == 0 || normB == 0) {
            return 0;
        }
        // Clamp to [-1, 1] because sqrt(normA) * sqrt(normB) can round slightly below dot on identical vectors.
        return Math.clamp(dot / (Math.sqrt(normA) * Math.sqrt(normB)), -1.0, 1.0);
    }
}
