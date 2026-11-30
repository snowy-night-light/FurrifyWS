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
package ws.furrify.core.model;


import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.annotation.JsonDeserialize;

import java.util.ArrayList;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
@JsonDeserialize(as = RestPageImpl.class)
public class RestPageImpl<T> extends PageImpl<T> {

    /** Reads both shapes: Spring Data's PagedModel ({@code page: {...}}) and a plain PageImpl (fields at the top). */
    @JsonCreator(mode = JsonCreator.Mode.PROPERTIES)
    public RestPageImpl(@JsonProperty("content") List<T> content,
                        @JsonProperty("page") JsonNode page,
                        @JsonProperty("number") Integer number,
                        @JsonProperty("size") Integer size,
                        @JsonProperty("totalElements") Long totalElements) {
        this(content == null ? new ArrayList<>() : content,
                pageRequest(page != null && page.has("number") ? page.get("number").asInt() : number,
                        page != null && page.has("size") ? page.get("size").asInt() : size),
                page != null && page.has("totalElements") ? page.get("totalElements").asLong()
                        : totalElements == null ? 0 : totalElements);
    }

    private static Pageable pageRequest(Integer number, Integer size) {
        return PageRequest.of(number == null ? 0 : number, size == null || size == 0 ? 1 : size);
    }

    public RestPageImpl(List<T> content, Pageable pageable, long total) {
        super(content, pageable, total);
    }

    public RestPageImpl(List<T> content) {
        super(content);
    }

    public RestPageImpl() {
        super(new ArrayList<>());
    }
}