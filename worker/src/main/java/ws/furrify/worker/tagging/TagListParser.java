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
package ws.furrify.worker.tagging;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Utilities for splitting delimited tag lists and filtering out prose. */
final class TagListParser {

    // Delimiters: , ; | • ·, spaced +/&/dashes. Slashes are excluded so "a/b" and "a / b" stay intact.
    private static final Pattern SEPARATORS = Pattern.compile("\\s*[,;|\u2022\u00b7]\\s*|\\s+[+&]\\s+|\\s+[-\u2013\u2014]\\s+");
    private static final Pattern LAST_AND = Pattern.compile("(?i)\\s+(?:and|&)\\s+");
    // Handles Oxford comma items like ", and c".
    private static final Pattern LEADING_AND = Pattern.compile("(?i)^(?:and|or|&)\\s+");
    private static final Pattern BEFORE_HASH = Pattern.compile("\\s+(?=#)");
    private static final Pattern LEADING_BULLET = Pattern.compile("^(?:[-*\u2022\u2013\u2014>]|\\d{1,2}[.)])\\s*");
    private static final Pattern EDGE_PUNCTUATION = Pattern.compile("^[\\s\"'\u201c\u201d\u2018\u2019(\\[{*_~#]+|[\\s\"'\u201c\u201d\u2018\u2019)\\]}*_~.!?:]+$");
    private static final Pattern SENTENCE_INSIDE = Pattern.compile("[.!?]\\s+\\S");
    private static final Pattern WORDS = Pattern.compile("\\s+");
    private static final Pattern SENTENCE_END = Pattern.compile("[.!?](?:\\s|$)");

    private TagListParser() {
    }

    static boolean isBulletLine(String line) {
        return LEADING_BULLET.matcher(line).lookingAt();
    }

    static String stripBullet(String line) {
        return LEADING_BULLET.matcher(line).replaceFirst("");
    }

    static List<String> splitItems(String line) {
        List<String> items = new ArrayList<>();
        String text = stripBullet(line.strip());
        String[] parts = SEPARATORS.split(text);
        for (int i = 0; i < parts.length; i++) {
            String part = LEADING_AND.matcher(parts[i].strip()).replaceFirst("");
            // Split trailing "and"/"&" inside the last item (e.g. "a, b and c").
            if (parts.length > 1 && i == parts.length - 1) {
                for (String last : LAST_AND.split(part)) {
                    addItemsSplitOnHashtags(items, last);
                }
            } else {
                addItemsSplitOnHashtags(items, part);
            }
        }
        return items;
    }

    private static void addItemsSplitOnHashtags(List<String> items, String part) {
        for (String piece : BEFORE_HASH.split(part)) {
            String item = trimEdgePunctuation(piece);
            if (!item.isEmpty()) {
                items.add(item);
            }
        }
    }

    static String trimEdgePunctuation(String item) {
        String previous;
        String text = item.strip();
        do {
            previous = text;
            text = EDGE_PUNCTUATION.matcher(text).replaceAll("").strip();
        } while (!text.equals(previous));
        return text;
    }

    static int wordCount(String text) {
        String stripped = text.strip();
        return stripped.isEmpty() ? 0 : WORDS.split(stripped).length;
    }

    static boolean looksLikeTag(String item, int maxWords) {
        int words = wordCount(item);
        return words >= 1 && words <= maxWords && item.length() <= 48 && item.indexOf(':') < 0
                && !SENTENCE_INSIDE.matcher(item).find();
    }

    static String extractFirstSentence(String text) {
        java.util.regex.Matcher matcher = SENTENCE_END.matcher(text);
        return matcher.find() ? text.substring(0, matcher.start()) : text;
    }
}
