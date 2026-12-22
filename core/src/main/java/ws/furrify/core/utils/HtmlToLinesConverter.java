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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Converts HTML into plain-text lines.
 * Empty strings mark paragraph breaks.
 */
public final class HtmlToLinesConverter {

    private static final Pattern LINE_BREAKS = Pattern.compile(
            "(?i)<br\\s*/?>|<hr\\s*/?>|</(?:p|div|ul|ol|h[1-6]|tr|dt|dd|blockquote|section|article|header|footer|pre|table)\\s*>");
    private static final Pattern PARAGRAPH_STARTS = Pattern.compile("(?i)<(?:p|div|h[1-6]|blockquote|table)(?:\\s[^>]*)?>");
    private static final Pattern LIST_ITEMS = Pattern.compile("(?i)<li(?:\\s[^>]*)?>");
    private static final Pattern HTML_TAGS = Pattern.compile("<[^>]*>");
    private static final Pattern HTML_ENTITIES = Pattern.compile("&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[a-zA-Z]{2,8});");
    private static final Map<String, String> NAMED_ENTITIES = Map.of(
            "amp", "&", "lt", "<", "gt", ">", "quot", "\"", "apos", "'", "nbsp", " ",
            "ndash", "–", "mdash", "—", "bull", "•", "hellip", "…");

    private HtmlToLinesConverter() {
    }

    public static List<String> toLines(String html) {
        List<String> lines = new ArrayList<>();
        if (html == null || html.isBlank()) {
            return lines;
        }
        String text = PARAGRAPH_STARTS.matcher(html).replaceAll("\n\n");
        text = LIST_ITEMS.matcher(text).replaceAll("\n• ");
        text = LINE_BREAKS.matcher(text).replaceAll("\n");
        text = HTML_TAGS.matcher(text).replaceAll("");
        text = decodeHtmlEntities(text);

        boolean lastBlank = true;
        for (String line : text.split("\\R", -1)) {
            String trimmed = line.replace('\u00A0', ' ').strip();
            if (trimmed.isEmpty()) {
                if (!lastBlank) {
                    lines.add("");
                }
                lastBlank = true;
            } else {
                lines.add(trimmed);
                lastBlank = false;
            }
        }
        if (!lines.isEmpty() && lines.getLast().isEmpty()) {
            lines.remove(lines.size() - 1);
        }
        return lines;
    }

    private static String decodeHtmlEntities(String text) {
        Matcher matcher = HTML_ENTITIES.matcher(text);
        StringBuilder decoded = new StringBuilder();
        while (matcher.find()) {
            String entity = matcher.group(1);
            String replacement;
            if (entity.startsWith("#x") || entity.startsWith("#X")) {
                replacement = decodeCodePoint(entity.substring(2), 16);
            } else if (entity.startsWith("#")) {
                replacement = decodeCodePoint(entity.substring(1), 10);
            } else {
                replacement = NAMED_ENTITIES.get(entity.toLowerCase());
            }
            matcher.appendReplacement(decoded, Matcher.quoteReplacement(replacement != null ? replacement : matcher.group()));
        }
        matcher.appendTail(decoded);
        return decoded.toString();
    }

    private static String decodeCodePoint(String digits, int radix) {
        try {
            int codePoint = Integer.parseInt(digits, radix);
            return Character.isValidCodePoint(codePoint) ? new String(Character.toChars(codePoint)) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
