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

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * HTTP client for an Ollama server ({@code /api/tags}, {@code /api/embed}, {@code /api/chat}).
 * Disabled when {@code furrify.worker.tasks.tag-dedupe.ollama-url} is blank.
 */
@Slf4j
@Component
public class OllamaLlmClient implements LlmClient {

    private static final Duration REACHABLE_CHECK_EVERY = Duration.ofMinutes(1);

    private final RestClient rest;
    private final String url;
    private final JsonMapper jsonMapper;
    private final String chatModel;
    private final String embedModel;
    private final Integer chatNumGpu;
    private final Integer chatNumCtx;
    private final Integer embedNumGpu;
    private final boolean disableThinking;

    private volatile long checkedAt;
    private volatile Boolean reachable; // null until checked

    public OllamaLlmClient(JsonMapper jsonMapper,
                        @Value("${furrify.worker.tasks.tag-dedupe.ollama-url:}") String url,
                        @Value("${furrify.worker.tasks.tag-dedupe.chat-model:gemma4:12b-it-qat}") String chatModel,
                        @Value("${furrify.worker.tasks.tag-dedupe.embed-model:bge-m3}") String embedModel,
                        @Value("${furrify.worker.tasks.tag-dedupe.chat-num-gpu:}") String chatNumGpu,
                        @Value("${furrify.worker.tasks.tag-dedupe.chat-num-ctx:}") String chatNumCtx,
                        @Value("${furrify.worker.tasks.tag-dedupe.embed-num-gpu:}") String embedNumGpu,
                        @Value("${furrify.worker.tasks.tag-dedupe.disable-thinking:true}") boolean disableThinking,
                        @Value("${furrify.worker.tasks.tag-dedupe.timeout-seconds:120}") int timeoutSeconds) {
        this.jsonMapper = jsonMapper;
        this.chatModel = chatModel;
        this.embedModel = embedModel;
        this.chatNumGpu = parseOptionalInt("furrify.worker.tasks.tag-dedupe.chat-num-gpu", chatNumGpu, -1);
        this.chatNumCtx = parseOptionalInt("furrify.worker.tasks.tag-dedupe.chat-num-ctx", chatNumCtx, 1);
        this.embedNumGpu = parseOptionalInt("furrify.worker.tasks.tag-dedupe.embed-num-gpu", embedNumGpu, -1);
        this.disableThinking = disableThinking;
        this.url = url == null ? null : url.replaceAll("/+$", "");
        if (url == null || url.isBlank()) {
            this.rest = null;
            log.info("Tag dedupe is off: no Ollama address (FURRIFY_OLLAMA_URL)");
        } else {
            SimpleClientHttpRequestFactory requests = new SimpleClientHttpRequestFactory();
            requests.setConnectTimeout(Duration.ofSeconds(5));
            requests.setReadTimeout(Duration.ofSeconds(timeoutSeconds));
            this.rest = RestClient.builder().baseUrl(this.url).requestFactory(requests).build();
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    void checkConnectionOnStartup() {
        if (rest != null) {
            isReachable();
        }
    }

    @Override
    public boolean isConfigured() {
        return rest != null;
    }

    @Override
    public boolean isReachable() {
        if (rest == null) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (reachable != null && now - checkedAt < REACHABLE_CHECK_EVERY.toMillis()) {
            return reachable;
        }
        boolean up;
        String problem = null;
        try {
            Tags tags = jsonMapper.readValue(rest.get().uri("/api/tags").retrieve().body(String.class), Tags.class);
            // Both models are required; embeddings find synonyms with different spellings.
            List<String> missing = new ArrayList<>();
            if (!hasModel(tags, chatModel)) missing.add(chatModel);
            if (!hasModel(tags, embedModel)) missing.add(embedModel);
            up = missing.isEmpty();
            if (!up) {
                problem = "it has no model " + String.join(" or ", missing.stream().map(model -> "'" + model + "'").toList())
                        + ", pull it with " + String.join(" and ", missing.stream().map(model -> "`ollama pull " + model + "`").toList());
            }
        } catch (RuntimeException e) {
            up = false;
            problem = e.getMessage();
        }
        if (!Boolean.valueOf(up).equals(reachable)) {
            if (up) {
                log.info("Connected to Ollama at {} (chat model '{}' [num_gpu={}, num_ctx={}], embed model '{}' [num_gpu={}]): tag dedupe tasks can run",
                        url, chatModel, chatNumGpu == null ? "auto" : chatNumGpu, chatNumCtx == null ? "default" : chatNumCtx,
                        embedModel, embedNumGpu == null ? "auto" : embedNumGpu);
            } else {
                log.warn("Can't use Ollama at {}: {}. Tag dedupe tasks wait, checked again every minute", url, problem);
            }
        }
        reachable = up;
        checkedAt = now;
        return up;
    }

    private static boolean hasModel(Tags tags, String model) {
        return tags.models() == null || tags.models().stream().anyMatch(listed -> sameModel(listed.name(), model));
    }

    /** Treats "model" and "model:latest" as the same model name. */
    private static boolean sameModel(String listed, String wanted) {
        return listed != null && (listed.equals(wanted) || listed.equals(wanted + ":latest"));
    }

    @Override
    public String chatModel() {
        return chatModel;
    }

    @Override
    public List<float[]> embed(List<String> texts) {
        if (texts.isEmpty()) {
            return List.of();
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", embedModel);
        body.put("input", texts);
        if (embedNumGpu != null) {
            body.put("options", Map.of("num_gpu", embedNumGpu));
        }
        Embeddings response = jsonMapper.readValue(post("/api/embed", body), Embeddings.class);
        if (response.embeddings() == null || response.embeddings().size() != texts.size()) {
            throw new LlmUnavailableException("Ollama returned no embeddings from model '" + embedModel + "'", null);
        }
        List<float[]> vectors = new ArrayList<>(texts.size());
        for (List<Double> embedding : response.embeddings()) {
            float[] vector = new float[embedding.size()];
            for (int i = 0; i < vector.length; i++) {
                vector[i] = embedding.get(i).floatValue();
            }
            vectors.add(vector);
        }
        return vectors;
    }

    @Override
    public String chatJson(String system, String user, Map<String, Object> schema) {
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("temperature", 0);
        if (chatNumGpu != null) {
            options.put("num_gpu", chatNumGpu);
        }
        if (chatNumCtx != null) {
            options.put("num_ctx", chatNumCtx);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", chatModel);
        body.put("messages", List.of(Map.of("role", "system", "content", system), Map.of("role", "user", "content", user)));
        body.put("stream", false);
        body.put("format", schema);
        body.put("options", options);
        if (disableThinking) {
            body.put("think", false);
        }
        Chat response = jsonMapper.readValue(post("/api/chat", body), Chat.class);
        if (response.message() == null || response.message().content() == null) {
            throw new LlmUnavailableException("Ollama returned no message from model '" + chatModel + "'", null);
        }
        return response.message().content();
    }

    private static Integer parseOptionalInt(String name, String value, int min) {
        if (value == null || value.isBlank()) {
            return null;
        }
        int parsed;
        try {
            parsed = Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid integer for " + name + ": '" + value + "'", e);
        }
        if (parsed < min) {
            throw new IllegalArgumentException("Value for " + name + " must be >= " + min + ", got " + parsed);
        }
        return parsed;
    }

    private String post(String path, Object body) {
        if (rest == null) {
            throw new LlmUnavailableException("No Ollama address is set", null);
        }
        try {
            return rest.post().uri(path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(jsonMapper.writeValueAsString(body))
                    .retrieve()
                    .body(String.class);
        } catch (RestClientException e) {
            reachable = false;
            checkedAt = System.currentTimeMillis();
            throw new LlmUnavailableException("Ollama request " + path + " failed: " + e.getMessage(), e);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Tags(List<Model> models) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Model(String name) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Embeddings(List<List<Double>> embeddings) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Chat(Message message) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Message(String role, String content) {
    }
}
