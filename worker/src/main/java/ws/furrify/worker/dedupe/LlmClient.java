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

import java.util.List;
import java.util.Map;

public interface LlmClient {

    boolean isConfigured();

    /** Whether the server responds (cached for one minute). */
    boolean isReachable();

    /** Model name used for {@link #chatJson}, stored with each decision. */
    String chatModel();

    List<float[]> embed(List<String> texts);

    /** Replies with JSON matching {@code schema}. */
    String chatJson(String system, String user, Map<String, Object> schema);
}
