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

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TagShortlisterTest {

    private final ExistingTag romance = new ExistingTag(UUID.randomUUID(), "romance", "romance", List.of("romantic story"), "content");
    private final ExistingTag adventure = new ExistingTag(UUID.randomUUID(), "adventure", "adventure", List.of(), null);
    private final ExistingTag drama = new ExistingTag(UUID.randomUUID(), "drama", "drama", List.of(), null);
    private final List<TagShortlister.NamedTag> names = TagShortlister.expandTagNames(List.of(romance, adventure, drama));

    @Test
    void spellingFindsTypos() {
        List<TagShortlistEntry> list = new TagShortlister(0.8, 0.8, 5).shortlist(new DescriptionTagCandidate("advnture", 3), names, null);

        assertEquals(1, list.size());
        assertEquals(adventure.id(), list.get(0).tag().id());
    }

    @Test
    void embeddingsFindSynonymsAndEachTagComesOnce() {
        Map<String, float[]> vectors = Map.of(
                "love story", new float[]{1, 0.1f},
                "romance", new float[]{1, 0},
                "romantic story", new float[]{1, 0.05f},
                "adventure", new float[]{0, 1},
                "drama", new float[]{-1, 0});
        List<TagShortlistEntry> list = new TagShortlister(0.8, 0.8, 5).shortlist(new DescriptionTagCandidate("love story", 10), names, vectors);

        assertEquals(1, list.size());
        assertEquals(romance.id(), list.get(0).tag().id());
        assertEquals("romantic story", list.get(0).matchedName());
    }

    @Test
    void nothingCloseIsAnEmptyList() {
        assertTrue(new TagShortlister(0.8, 0.8, 5).shortlist(new DescriptionTagCandidate("wholesome", 1), names, null).isEmpty());
    }
}
