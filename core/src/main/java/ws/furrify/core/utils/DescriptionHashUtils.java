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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Computes a shared SHA-256 hash of a book's long and short HTML descriptions
 * so storage and worker can check whether the description changed.
 */
public final class DescriptionHashUtils {

    private DescriptionHashUtils() {
    }

    /** Returns a 64-character SHA-256 hex hash of both descriptions; null is treated as empty. */
    public static String hash(String descriptionHtml, String shortDescriptionHtml) {
        String text = nullToEmpty(descriptionHtml) + '\u0000' + nullToEmpty(shortDescriptionHtml);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    public static boolean hasText(String descriptionHtml, String shortDescriptionHtml) {
        return !nullToEmpty(descriptionHtml).isBlank() || !nullToEmpty(shortDescriptionHtml).isBlank();
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
