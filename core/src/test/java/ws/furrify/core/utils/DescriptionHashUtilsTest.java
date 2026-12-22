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

class DescriptionHashUtilsTest {

    @Test
    void sameTextSameHash() {
        assertEquals(DescriptionHashUtils.hash("<p>a</p>", "b"), DescriptionHashUtils.hash("<p>a</p>", "b"));
        assertEquals(64, DescriptionHashUtils.hash(null, null).length());
    }

    @Test
    void bothDescriptionsCount() {
        assertNotEquals(DescriptionHashUtils.hash("a", "b"), DescriptionHashUtils.hash("a", "c"));
        // moving text from one description to the other is a change
        assertNotEquals(DescriptionHashUtils.hash("ab", ""), DescriptionHashUtils.hash("a", "b"));
        assertEquals(DescriptionHashUtils.hash(null, null), DescriptionHashUtils.hash("", ""));
    }

    @Test
    void hasText() {
        assertFalse(DescriptionHashUtils.hasText(null, "  "));
        assertTrue(DescriptionHashUtils.hasText(null, "x"));
    }
}
