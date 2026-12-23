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

/** LLM verdict comparing a description tag candidate against an existing tag or common name. */
public enum TagDedupeVerdict {
    /** Same tag under another spelling; candidate becomes an alias. */
    ALIAS,
    /** Narrower kind of the matched tag; creates a {@code TagImplication} (or splits when {@code otherTagNames} is set). */
    IMPLIES,
    /** Related topic, but not the same tag or an implication. */
    RELATED,
    /** No existing tag matches this candidate. */
    NO_MATCH
}
