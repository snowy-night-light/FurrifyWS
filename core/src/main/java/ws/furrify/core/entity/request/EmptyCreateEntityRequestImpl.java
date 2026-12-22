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
package ws.furrify.core.entity.request;

import lombok.Data;
import ws.furrify.core.entity.BaseEntity;
import ws.furrify.core.entity.dto.BaseEntityDTO;

/** Empty concrete create request for controllers that do not support creating entities via the API. */
@Data
public class EmptyCreateEntityRequestImpl<ENTITY extends BaseEntity, DTO extends BaseEntityDTO<ENTITY>>
        implements EmptyCreateEntityRequest<ENTITY, DTO> {
}
