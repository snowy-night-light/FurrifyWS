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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Selects the closest existing tags by spelling or embedding similarity, deduplicated by tag ID and ordered by score. */
public final class TagShortlister {

    private final double minSpellingSimilarity;
    private final double minEmbeddingSimilarity;
    private final int maxResults;

    public TagShortlister(double minSpellingSimilarity, double minEmbeddingSimilarity, int maxResults) {
        this.minSpellingSimilarity = minSpellingSimilarity;
        this.minEmbeddingSimilarity = minEmbeddingSimilarity;
        this.maxResults = maxResults;
    }

    /** @param embeddingsByName embeddings keyed by normalized name/alias, or {@code null} for spelling-only matching. */
    public List<TagShortlistEntry> shortlist(DescriptionTagCandidate candidate, List<NamedTag> namedTags, Map<String, float[]> embeddingsByName) {
        float[] candidateEmbedding = embeddingsByName != null ? embeddingsByName.get(candidate.name()) : null;
        Map<UUID, TagShortlistEntry> bestEntryByTagId = new HashMap<>();

        for (NamedTag namedTag : namedTags) {
            double spellingSimilarity = TagNameSimilarity.spellingSimilarity(candidate.name(), namedTag.name());
            float[] tagEmbedding = candidateEmbedding != null ? embeddingsByName.get(namedTag.name()) : null;
            // Use -1 when embeddings are unavailable so score() falls back to spellingSimilarity and the threshold check fails.
            double embeddingSimilarity = tagEmbedding != null ? TagNameSimilarity.cosineSimilarity(candidateEmbedding, tagEmbedding) : -1;
            if (spellingSimilarity < minSpellingSimilarity && embeddingSimilarity < minEmbeddingSimilarity) {
                continue;
            }
            TagShortlistEntry candidateEntry = new TagShortlistEntry(namedTag.tag(), namedTag.name(), spellingSimilarity, embeddingSimilarity);
            // Keep only the strongest matching name or alias per tag ID so a tag is never shortlisted twice.
            bestEntryByTagId.merge(namedTag.tag().id(), candidateEntry,
                    (currentBest, incoming) -> incoming.score() > currentBest.score() ? incoming : currentBest);
        }

        List<TagShortlistEntry> sortedEntries = new ArrayList<>(bestEntryByTagId.values());
        // Break equal-score ties by tag name for deterministic ordering before truncating.
        sortedEntries.sort(Comparator.comparingDouble(TagShortlistEntry::score).reversed().thenComparing(entry -> entry.tag().name()));
        return sortedEntries.size() > maxResults ? List.copyOf(sortedEntries.subList(0, maxResults)) : sortedEntries;
    }

    /** Emits one entry for each tag's normalized name and each alias so matching covers all known spellings. */
    public static List<NamedTag> expandTagNames(List<ExistingTag> tags) {
        List<NamedTag> expandedNames = new ArrayList<>();
        for (ExistingTag existingTag : tags) {
            if (existingTag.normalizedName() != null) {
                expandedNames.add(new NamedTag(existingTag.normalizedName(), existingTag));
            }
            for (String alias : existingTag.aliases()) {
                expandedNames.add(new NamedTag(alias, existingTag));
            }
        }
        return expandedNames;
    }

    public record NamedTag(String name, ExistingTag tag) {
    }
}
