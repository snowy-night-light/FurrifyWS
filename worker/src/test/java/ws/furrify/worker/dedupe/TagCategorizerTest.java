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
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TagCategorizerTest {

    private static final Map<String, List<String>> CATEGORIES = Map.of("Characters", List.of("sherlock holmes"), "Weather", List.of("storm"));

    @Test
    void aFittingExistingCategoryIsUsedAsItIsWritten() {
        assertEquals("Characters", categorize(CATEGORIES, "{\"meaning\": \"a detective\", \"category\": \"character\"}"), "singular and case don't make a second one");
        assertEquals("Weather", categorize(CATEGORIES, "{\"meaning\": \"noise\", \"category\": \"Sky\"}", "{\"category\": \"Weather\"}", "{\"expected\": true}"));
    }

    @Test
    void aNewCategoryIsNamedWhenNoneFits() {
        assertEquals("Moods", categorize(Map.of(), "{\"meaning\": \"sad\", \"category\": \"Moods\"}"));
        assertEquals("Moods", categorize(CATEGORIES, "{\"meaning\": \"sad\", \"category\": \"Moods\"}", "{\"category\": \"none\"}"));
        assertEquals("Moods", categorize(CATEGORIES, "{\"meaning\": \"sad\", \"category\": \"Moods\"}", "{\"category\": \"Weather\"}", "{\"expected\": false}"),
                "a category that only came closest isn't used");
    }

    @Test
    void whatCantBeSortedGoesToOthers() {
        assertEquals("Others", categorize(CATEGORIES, "not json"));
        assertEquals("Others", categorize(CATEGORIES, "{\"meaning\": \"\", \"category\": \"Others\"}"));
        assertEquals("Others", categorize(CATEGORIES, "{\"meaning\": \"\", \"category\": \"" + "long ".repeat(20) + "\"}"));
        assertEquals("others", categorize(Map.of("others", List.of()), "not json"), "the library's own one is used");
    }

    @Test
    void theSortIsAskedWithoutShowingTheCategories() {
        TagNameCleanerTest.FakeLlm llm = new TagNameCleanerTest.FakeLlm("{\"meaning\": \"noise\", \"category\": \"Sky\"}", "{\"category\": \"none\"}");
        new TagCategorizer(llm, JsonMapper.builder().build()).categorize("thunder", CATEGORIES);
        assertTrue(!llm.asked.getFirst().contains("sherlock holmes") && llm.asked.get(1).contains("\"Characters\" (has \"sherlock holmes\")"));
    }

    private static String categorize(Map<String, List<String>> categories, String... replies) {
        return new TagCategorizer(new TagNameCleanerTest.FakeLlm(replies), JsonMapper.builder().build()).categorize("thunder", categories);
    }
}
