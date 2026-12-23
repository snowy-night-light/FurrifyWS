/*
 * Copyright © 2026 FurrifyWS
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package ws.furrify.core.utils;

import java.text.Normalizer;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Normalizes tag names, aliases, and extracted description tags into a spelling-insensitive key
 * (for example, {@code Sci_Fi}, {@code sci-fi}, and {@code sci  fi} all become {@code sci fi}).
 * Original names stay unchanged; this key is stored separately for lookups.
 */
public final class TagNameNormalizer {

    /** Maximum allowed length for a {@code Tag} or {@code TagAlias} name. */
    public static final int MAX_LENGTH = 64;

    private static final Pattern DIACRITICS = Pattern.compile("\\p{M}+");
    private static final Pattern APOSTROPHES = Pattern.compile("['\u2019`]");
    // Keep slashes between words (e.g. "sci-fi/fantasy", "alice/bob") and trim spaces around them.
    private static final Pattern SLASH = Pattern.compile("(?<=[a-z0-9])[\\s/]*/[\\s/]*(?=[a-z0-9])");
    private static final char KEPT_SLASH = '\u0001';
    private static final Pattern SEPARATORS = Pattern.compile("[^a-z0-9\u0001]+");
    private static final Pattern VALID = Pattern.compile("^[a-z0-9]+(?:[ /][a-z0-9]+)*$");
    private TagNameNormalizer() {
    }

    /**
     * Normalizes {@code name}: applies NFKC, strips accents, lowercases, removes apostrophes, keeps slashes
     * between words without surrounding spaces, and replaces other non-alphanumeric runs with one space.
     * Returns null if nothing valid remains or the result exceeds {@link #MAX_LENGTH}.
     */
    public static String normalize(String name) {
        if (name == null) {
            return null;
        }
        String text = Normalizer.normalize(name, Normalizer.Form.NFKC);
        text = DIACRITICS.matcher(Normalizer.normalize(text, Normalizer.Form.NFD)).replaceAll("");
        text = text.toLowerCase(Locale.ROOT);
        text = APOSTROPHES.matcher(text).replaceAll("");
        text = SLASH.matcher(text).replaceAll(String.valueOf(KEPT_SLASH));
        text = SEPARATORS.matcher(text).replaceAll(" ").strip().replace(KEPT_SLASH, '/');
        if (text.isEmpty() || text.length() > MAX_LENGTH || !VALID.matcher(text).matches()) {
            return null;
        }
        return text;
    }

    /**
     * Rough English singular form for comparing names (not for display).
     * Leaves short words and words ending in "ss", "us", or "is" unchanged.
     */
    public static String singular(String word) {
        if (word.length() > 4 && word.endsWith("ies")) return word.substring(0, word.length() - 3) + "y";
        if (word.length() > 4 && (word.endsWith("xes") || word.endsWith("ches") || word.endsWith("shes") || word.endsWith("sses"))) {
            return word.substring(0, word.length() - 2);
        }
        if (word.length() > 3 && word.endsWith("s") && !word.endsWith("ss") && !word.endsWith("us") && !word.endsWith("is")) {
            return word.substring(0, word.length() - 1);
        }
        return word;
    }

    /** Returns plural forms of the last word in {@code name} that {@link #singular} maps back to it. */
    public static Set<String> pluralsOf(String name) {
        int space = name.lastIndexOf(' ');
        String start = name.substring(0, space + 1);
        String word = name.substring(space + 1);
        Set<String> plurals = new LinkedHashSet<>();
        for (String plural : List.of(word + "s", word + "es", word.endsWith("y") ? word.substring(0, word.length() - 1) + "ies" : "")) {
            if (!plural.isEmpty() && !plural.equals(word) && singular(plural).equals(word)) {
                plurals.add(start + plural);
            }
        }
        return plurals;
    }
}
