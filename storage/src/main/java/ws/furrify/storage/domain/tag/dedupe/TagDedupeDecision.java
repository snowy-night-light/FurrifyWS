/*
 * furrify-storage-service - Furrify Workspace Project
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
package ws.furrify.storage.domain.tag.dedupe;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import lombok.experimental.SuperBuilder;
import ws.furrify.core.entity.UserScopedEntity;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Stores the worker's dedupe verdict for a description tag candidate in a library, avoiding duplicate LLM calls
 * and backing the user review queue. Library and tag are plain UUIDs to avoid foreign-key coupling on delete.
 */
@Entity
@Table(
        uniqueConstraints = @UniqueConstraint(name = "uk_tag_dedupe_library_candidate", columnNames = {"library_id", "candidate_name"}),
        indexes = {
                @Index(name = "idx_tag_dedupe_owner_status", columnList = "owner_id, status"),
                @Index(name = "idx_tag_dedupe_library", columnList = "library_id")
        })
@Getter
@Setter
@ToString
@SuperBuilder(toBuilder = true)
@NoArgsConstructor(access = AccessLevel.PUBLIC)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class TagDedupeDecision extends UserScopedEntity {

    @NotNull
    @Column(name = "library_id", nullable = false)
    UUID libraryId;

    /** Normalized candidate name from book descriptions. */
    @NotBlank
    @Column(name = "candidate_name", nullable = false, length = 64)
    String candidateName;

    /** Matched existing tag ID; null for {@code NO_MATCH} or unmatched name matches. */
    @Column
    UUID tagId;

    /** Matched tag or candidate name at decision time, for display. */
    @Column(length = 64)
    String tagName;

    /** Trimmed candidate name suggested for tag creation (e.g. "fantasy" for "fantasy themes"). */
    @Column(length = 64)
    String suggestedName;

    /** Additional tags a multi-tag candidate splits into alongside {@code tagName}. */
    @JdbcTypeCode(SqlTypes.JSON)
    List<String> otherTagNames;

    /** Suggested category names for new tags in {@code otherTagNames}. */
    @JdbcTypeCode(SqlTypes.JSON)
    Map<String, String> otherTagCategories;

    /** Suggested category name if {@code tagName} does not exist yet. */
    @Column(length = 64)
    String suggestedCategory;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    TagDedupeVerdict verdict;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    TagDedupeStatus status;

    /** Model confidence in [0, 1]. */
    @Column
    Double confidence;

    @Column(length = 500)
    String reason;

    @Column(length = 100)
    String model;

    /** Number of library books carrying this candidate when decided. */
    @Column
    Long books;
}
