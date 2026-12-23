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

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TagNameNormalizerTest {

    @Test
    void differentSpellingsNormalizeToSameKey() {
        assertEquals("sci fi", TagNameNormalizer.normalize("Sci_Fi"));
        assertEquals("sci fi", TagNameNormalizer.normalize("sci-fi"));
        assertEquals("sci fi", TagNameNormalizer.normalize("  sci   fi "));
        assertEquals("time travel", TagNameNormalizer.normalize("Time-Travel!!"));
        assertEquals("cafe", TagNameNormalizer.normalize("Café"));
        assertEquals("dont", TagNameNormalizer.normalize("don’t"));
    }

    @Test
    void invalidOrOversizedNamesReturnNull() {
        assertNull(TagNameNormalizer.normalize(null));
        assertNull(TagNameNormalizer.normalize("!!!"));
        assertNull(TagNameNormalizer.normalize("a".repeat(65)));
    }

    @Test
    void separatorsCollapseToSingleSpace() {
        assertEquals("time travel", TagNameNormalizer.normalize("time_travel"));
        assertEquals("time travel", TagNameNormalizer.normalize("_time-travel_"));
    }

    @Test
    void pluralsMapBackToSingular() {
        assertTrue(TagNameNormalizer.pluralsOf("spell").contains("spells"));
        assertTrue(TagNameNormalizer.pluralsOf("city").contains("cities"));
        assertTrue(TagNameNormalizer.pluralsOf("box").contains("boxes"));
        assertTrue(TagNameNormalizer.pluralsOf("magic potion").contains("magic potions"), "the last word is the plural one");
        assertFalse(TagNameNormalizer.pluralsOf("spell").contains("spelles"), "only forms singular() reads back");
        TagNameNormalizer.pluralsOf("book").forEach(plural -> assertEquals("book", TagNameNormalizer.singular(plural)));
    }

    @Test
    void slashesBetweenWordsAreKept() {
        assertEquals("a/b", TagNameNormalizer.normalize("A/B"));
        assertEquals("a/b", TagNameNormalizer.normalize("A / B"));
        assertEquals("theme w/o", TagNameNormalizer.normalize("Theme w/o"));
        assertEquals("time/travel", TagNameNormalizer.normalize("Time/Travel"));
        assertEquals("alice/bob", TagNameNormalizer.normalize("Alice / Bob"));
        assertEquals("windy", TagNameNormalizer.normalize("/windy/"), "a slash at an edge isn't between words");
    }

    @Test
    void wordsEndingInIsStayUnchanged() {
        assertEquals("analysis", TagNameNormalizer.singular("analysis"));
        assertEquals("oasis", TagNameNormalizer.singular("oasis"));
    }
}
