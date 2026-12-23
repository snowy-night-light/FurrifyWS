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

public enum TagDedupeStatus {
    /** Applied to the library; books with the candidate receive the resolved tag(s). */
    APPLIED,
    /** Awaiting user approval or rejection. */
    PENDING_REVIEW,
    /** Approved by the user; transitions to {@link #APPLIED} once processed. */
    APPROVED,
    /** Rejected by the user; not suggested again. */
    REJECTED,
    /** No matching tag found; eligible for re-check after the configured cooldown. */
    NO_MATCH
}
