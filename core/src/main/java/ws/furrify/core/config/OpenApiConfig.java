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
package ws.furrify.core.config;

import io.swagger.v3.oas.models.media.Schema;
import lombok.RequiredArgsConstructor;
import org.openapitools.jackson.nullable.JsonNullableJackson3Module;
import org.springdoc.core.customizers.PropertyCustomizer;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springdoc.core.providers.ObjectMapperProvider;
import org.springdoc.core.utils.SpringDocUtils;
import org.springframework.context.annotation.Bean;
import ws.furrify.core.model.StrategyIntf;


@RequiredArgsConstructor
public class OpenApiConfig {

    static {
        SpringDocUtils.getConfig().replaceWithClass(StrategyIntf.class, String.class);
    }

    @Bean
    public ObjectMapperProvider springdocObjectMapperProvider(SpringDocConfigProperties springDocConfigProperties) {
        ObjectMapperProvider.registerModules(new JsonNullableJackson3Module());
        return new ObjectMapperProvider(springDocConfigProperties);
    }

    @Bean
    public PropertyCustomizer jsonNullablePropertyCustomizer() {
        return (schema, type) -> {
            if (schema != null && type != null && type.getType() != null &&
                    type.getType().getTypeName().contains("org.openapitools.jackson.nullable.JsonNullable")) {
                // PropertyCustomizer hands over a raw Schema: a typed view keeps the calls checked
                Schema<?> property = (Schema<?>) schema;
                if (property.get$ref() != null) {
                    Schema<?> refSchema = new Schema<>();
                    refSchema.set$ref(property.get$ref());
                    property.set$ref(null);
                    property.addAllOfItem(refSchema);
                }
                property.setNullable(true);
            }
            return schema;
        };
    }
}
