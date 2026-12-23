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
package ws.furrify.storage.domain.tag.implication;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.validation.constraints.NotNull;
import lombok.*;
import lombok.experimental.SuperBuilder;
import ws.furrify.core.entity.UserScopedEntity;
import ws.furrify.storage.domain.tag.Tag;

/**
 * Links a narrower tag to a broader tag (e.g. "dark fantasy" -> "fantasy"). Both tags remain distinct, and books with
 * the narrower tag also receive the broader tag as an implied tag.
 */
@Entity
@Table(
        uniqueConstraints = @UniqueConstraint(name = "uk_tag_implication", columnNames = {"narrower_tag_id", "broader_tag_id"}),
        indexes = {
                @Index(name = "idx_tag_implication_owner", columnList = "owner_id"),
                @Index(name = "idx_tag_implication_narrower", columnList = "narrower_tag_id"),
                @Index(name = "idx_tag_implication_broader", columnList = "broader_tag_id")
        })
@Getter
@Setter
@ToString
@SuperBuilder(toBuilder = true)
@NoArgsConstructor(access = AccessLevel.PUBLIC)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class TagImplication extends UserScopedEntity {
    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "narrower_tag_id")
    @NotNull
    Tag narrowerTag;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "broader_tag_id")
    @NotNull
    Tag broaderTag;
}
