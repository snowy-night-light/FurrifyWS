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
package ws.furrify.worker.domain.worker.tag;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import lombok.experimental.SuperBuilder;
import ws.furrify.worker.domain.worker.UserWorkerTask;

import java.util.UUID;

/** Worker task that asks an LLM to match unmatched book description tag names against a library's existing tags. */
@Entity
@Table(indexes = {
        @Index(name = "idx_tduwt_status_created", columnList = "status, created_at"),
        @Index(name = "idx_tduwt_status_launch", columnList = "status, launch_id"),
        @Index(name = "idx_tduwt_owner", columnList = "owner_id")
})
@Getter
@Setter
@ToString
@SuperBuilder(toBuilder = true)
@NoArgsConstructor(access = AccessLevel.PUBLIC)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class TagDedupeUserWorkerTask extends UserWorkerTask {

    @Column(nullable = false)
    UUID sourceLibraryReferenceId;

    @Column
    Integer candidatesChecked;

    @Column
    Integer aliasesApplied;

    @Column
    Integer sentToReview;
}
