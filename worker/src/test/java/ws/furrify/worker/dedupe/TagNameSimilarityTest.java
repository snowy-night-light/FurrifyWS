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
/*
- furrify-worker-service - Furrify Workspace Project
- Copyright © 2026 FurrifyWS
 *
- This program is free software: you can redistribute it and/or modify
- it under the terms of the GNU Affero General Public License as published by
- the Free Software Foundation, either version 3 of the License, or
- (at your option) any later version.
 *
- This program is distributed in the hope that it will be useful,
- but WITHOUT ANY WARRANTY; without even the implied warranty of
- MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
- GNU Affero General Public License for more details.
 *
- You should have received a copy of the GNU Affero General Public License
- along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package ws.furrify.worker.dedupe;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TagNameSimilarityTest {

    @Test
    void typosAndPluralsAreClose() {
        assertTrue(TagNameSimilarity.spellingSimilarity("advnture", "adventure") >= 0.85);
        assertEquals(1.0, TagNameSimilarity.spellingSimilarity("big trees", "big tree"));
        assertEquals(1.0, TagNameSimilarity.spellingSimilarity("stories", "story"));
        assertTrue(TagNameSimilarity.spellingSimilarity("rainy", "sandy") < 0.8);
    }

    @Test
    void emptyAndBlankStringsDoNotProduceNaN() {
        assertEquals(1.0, TagNameSimilarity.spellingSimilarity("", ""));
        assertEquals(0.0, TagNameSimilarity.spellingSimilarity("", "adventure"));
        assertEquals(0.0, TagNameSimilarity.spellingSimilarity("adventure", ""));
        assertEquals(0.0, TagNameSimilarity.wordOverlap("", ""));
        assertEquals(0.0, TagNameSimilarity.wordOverlap("   ", "   "));
        assertEquals(0, TagNameSimilarity.levenshtein("", ""));
        assertEquals(3, TagNameSimilarity.levenshtein("abc", ""));
        assertEquals(3, TagNameSimilarity.levenshtein("", "abc"));
    }

    @Test
    void addedWordsMeanAKindOf() {
        assertEquals(1, TagNameSimilarity.compareWordContainment("light rain", "rain"));
        assertEquals(-1, TagNameSimilarity.compareWordContainment("magic", "dark magic"));
        assertEquals(0, TagNameSimilarity.compareWordContainment("wizard", "magic"));
        assertEquals(0, TagNameSimilarity.compareWordContainment("story", "stories"));
        assertEquals(0, TagNameSimilarity.compareWordContainment("", ""));
        assertEquals(0, TagNameSimilarity.compareWordContainment("   ", ""));
    }

    @Test
    void numbersMustAgree() {
        assertTrue(TagNameSimilarity.numbersDiffer("season 1", "season 2"));
        assertFalse(TagNameSimilarity.numbersDiffer("season 1", "seasons 1"));
        assertFalse(TagNameSimilarity.numbersDiffer("sf", "science fiction"));
    }

    @Test
    void pairingsOfDifferentSizesDiffer() {
        assertTrue(TagNameSimilarity.pairingSizesDiffer("a/b/c", "a/b"));
        assertFalse(TagNameSimilarity.pairingSizesDiffer("a x b", "a/b"));
        assertFalse(TagNameSimilarity.pairingSizesDiffer("client/server", "client"));
    }

    @Test
    void cosineSimilarity() {
        assertEquals(1.0, TagNameSimilarity.cosineSimilarity(new float[]{1, 2}, new float[]{2, 4}), 1e-9);
        assertEquals(0.0, TagNameSimilarity.cosineSimilarity(new float[]{1, 0}, new float[]{0, 1}), 1e-9);
        assertEquals(-1.0, TagNameSimilarity.cosineSimilarity(new float[]{1, 0}, new float[]{-1, 0}), 1e-9);
    }

    @Test
    void cosineSimilarityEdgeCases() {
        assertEquals(0.0, TagNameSimilarity.cosineSimilarity(new float[]{0, 0}, new float[]{1, 2}));
        assertEquals(0.0, TagNameSimilarity.cosineSimilarity(new float[]{}, new float[]{}));
        assertEquals(1.0, TagNameSimilarity.cosineSimilarity(new float[]{1, 0}, new float[]{1, 0, 5}), 1e-9);

        float[] repeated = new float[]{0.1f, 0.2f, 0.3f, 0.4f};
        double selfSimilarity = TagNameSimilarity.cosineSimilarity(repeated, repeated);
        assertEquals(1.0, selfSimilarity, 1e-9);
        assertTrue(selfSimilarity >= -1.0 && selfSimilarity <= 1.0);
    }

    @Test
    void namesWrittenDifferentlyAreAlike() {
        assertTrue(TagNameSimilarity.hasSameCanonicalSpelling("book marking", "bookmarking"));
        assertTrue(TagNameSimilarity.hasSameCanonicalSpelling("dragons", "dragon"));
        assertTrue(TagNameSimilarity.hasSameCanonicalSpelling("day dreams", "daydream"));
        assertTrue(TagNameSimilarity.hasSameCanonicalSpelling("spin offs", "spin off"), "a short last word is plural too");
        assertTrue(TagNameSimilarity.hasSameCanonicalSpelling("a/b", "b/a"));
        assertTrue(TagNameSimilarity.hasSameCanonicalSpelling("red x blue", "blue x red"));
        assertTrue(TagNameSimilarity.hasSameCanonicalSpelling("world-building", "worldbuilding"));
        assertFalse(TagNameSimilarity.hasSameCanonicalSpelling("big tree", "tree"));
        assertFalse(TagNameSimilarity.hasSameCanonicalSpelling("word play", "pun play"));
        assertFalse(TagNameSimilarity.hasSameCanonicalSpelling("princess", "prince"));
    }
}