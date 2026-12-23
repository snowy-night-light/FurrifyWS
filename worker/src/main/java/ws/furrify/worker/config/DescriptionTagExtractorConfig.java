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
package ws.furrify.worker.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import ws.furrify.worker.tagging.BookDescriptionTagExtractor;
import ws.furrify.worker.tagging.DescriptionTagExtractorSettings;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Builds the {@link DescriptionTagExtractorSettings} bean. Comma-separated properties
 * {@code furrify.worker.tasks.description-tags.extra-labels}, {@code .extra-negative-labels},
 * and {@code .extra-ignored} extend the default lists on {@link BookDescriptionTagExtractor}.
 */
@Configuration
class DescriptionTagExtractorConfig {

    @Bean
    DescriptionTagExtractorSettings descriptionTagExtractorSettings(
            @Value("${furrify.worker.tasks.description-tags.extra-labels:}") List<String> extraLabels,
            @Value("${furrify.worker.tasks.description-tags.extra-negative-labels:}") List<String> extraNegativeLabels,
            @Value("${furrify.worker.tasks.description-tags.extra-ignored:}") List<String> extraIgnored) {
        return DescriptionTagExtractorSettings.of(
                mergeWithDefaults(BookDescriptionTagExtractor.DEFAULT_LABELS, extraLabels),
                mergeWithDefaults(BookDescriptionTagExtractor.DEFAULT_NEGATIVE_LABELS, extraNegativeLabels),
                mergeWithDefaults(BookDescriptionTagExtractor.DEFAULT_IGNORED, extraIgnored));
    }

    private static Set<String> mergeWithDefaults(Set<String> defaults, List<String> extra) {
        Set<String> all = new HashSet<>(defaults);
        if (extra != null) {
            extra.stream().filter(value -> value != null && !value.isBlank()).forEach(all::add);
        }
        return all;
    }
}
