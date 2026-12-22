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
package ws.furrify.storage.domain.tag.alias;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Index;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.*;
import lombok.experimental.SuperBuilder;
import ws.furrify.core.utils.TagNameNormalizer;
import ws.furrify.core.entity.UserScopedEntity;
import ws.furrify.storage.domain.tag.Tag;

@Entity
@Table(indexes = {
        @Index(name = "idx_tag_alias_target_tag", columnList = "target_tag_id"),
        @Index(name = "idx_tag_alias_normalized", columnList = "normalized_alias")
})
@Getter
@Setter
@ToString
@SuperBuilder(toBuilder = true)
@NoArgsConstructor(access = AccessLevel.PUBLIC)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class TagAlias extends UserScopedEntity {
    @ManyToOne(fetch = FetchType.EAGER)
    Tag targetTag;

    @Column(unique = true, length = 64)
    @Size(max = 64)
    @NotBlank
    @Pattern(regexp = "^[ _-]*[a-z0-9]+(?:(?:[ _-]+|[ _-]*/[ _-]*)[a-z0-9]+)*[ _-]*$")
    String alias;

    /** Normalized form of {@link #alias}, kept in sync automatically. */
    @Column(length = 64)
    String normalizedAlias;

    public void setAlias(String alias) {
        this.alias = alias;
        this.normalizedAlias = TagNameNormalizer.normalize(alias);
    }

    @Override
    protected void onCreate() {
        super.onCreate();
        syncNormalizedAlias();
    }

    @Override
    protected void onUpdate() {
        super.onUpdate();
        syncNormalizedAlias();
    }

    public void syncNormalizedAlias() {
        this.normalizedAlias = TagNameNormalizer.normalize(alias);
    }
}
