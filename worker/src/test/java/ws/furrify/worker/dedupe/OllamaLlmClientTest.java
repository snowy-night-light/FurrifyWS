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

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class OllamaLlmClientTest {

    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private HttpServer server;
    private String baseUrl;
    private final AtomicReference<String> lastPath = new AtomicReference<>();
    private final AtomicReference<String> lastBody = new AtomicReference<>();
    private final AtomicReference<String> tagsResponse = new AtomicReference<>("{\"models\":[]}");

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/tags", exchange -> reply(exchange, tagsResponse.get()));
        server.createContext("/api/embed", exchange -> {
            lastPath.set(exchange.getRequestURI().getPath());
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            reply(exchange, "{\"embeddings\":[[0.5,1.0]]}");
        });
        server.createContext("/api/chat", exchange -> {
            lastPath.set(exchange.getRequestURI().getPath());
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            reply(exchange, "{\"message\":{\"role\":\"assistant\",\"content\":\"{\\\"ok\\\":true}\"}}");
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void embedSendsConfiguredNumGpuOption() {
        OllamaLlmClient client = new OllamaLlmClient(jsonMapper, baseUrl, "gemma4:12b-it-qat", "bge-m3", "", "", "0", true, 30);

        List<float[]> vectors = client.embed(List.of("magic"));

        assertEquals("/api/embed", lastPath.get());
        assertEquals(1, vectors.size());
        assertArrayEquals(new float[]{0.5f, 1.0f}, vectors.getFirst());
        JsonNode body = jsonMapper.readTree(lastBody.get());
        assertEquals("bge-m3", body.get("model").asString());
        assertEquals(0, body.get("options").get("num_gpu").asInt());
    }

    @Test
    void embedOmitsOptionsWhenNumGpuIsBlank() {
        OllamaLlmClient client = new OllamaLlmClient(jsonMapper, baseUrl, "gemma4:12b-it-qat", "bge-m3-cpu", "", "", "", true, 30);

        client.embed(List.of("magic"));

        JsonNode body = jsonMapper.readTree(lastBody.get());
        assertEquals("bge-m3-cpu", body.get("model").asString());
        assertNull(body.get("options"));
    }

    @Test
    void chatOmitsOptionalGpuAndCtxWhenBlank() {
        OllamaLlmClient client = new OllamaLlmClient(jsonMapper, baseUrl, "gemma4:12b-it-qat", "bge-m3", " ", "", "0", true, 30);

        String response = client.chatJson("sys", "usr", Map.of("type", "object"));

        assertEquals("{\"ok\":true}", response);
        JsonNode options = jsonMapper.readTree(lastBody.get()).get("options");
        assertEquals(0, options.get("temperature").asInt());
        assertNull(options.get("num_gpu"));
        assertNull(options.get("num_ctx"));
    }

    @Test
    void chatIncludesConfiguredNumGpuAndNumCtx() {
        OllamaLlmClient client = new OllamaLlmClient(jsonMapper, baseUrl, "gemma4:12b-it-qat", "bge-m3", "-1", "4096", "0", true, 30);

        client.chatJson("sys", "usr", Map.of("type", "object"));

        JsonNode options = jsonMapper.readTree(lastBody.get()).get("options");
        assertEquals(0, options.get("temperature").asInt());
        assertEquals(-1, options.get("num_gpu").asInt());
        assertEquals(4096, options.get("num_ctx").asInt());
    }

    @Test
    void acceptsCustomDerivedModelTagWithoutLatestSuffix() {
        tagsResponse.set("{\"models\":[{\"name\":\"gemma4:12b-it-qat\"},{\"name\":\"bge-m3-cpu:latest\"}]}");
        OllamaLlmClient client = new OllamaLlmClient(jsonMapper, baseUrl, "gemma4:12b-it-qat", "bge-m3-cpu", "", "", "0", true, 30);

        assertTrue(client.isReachable());
    }

    @Test
    void rejectsInvalidNumericOptions() {
        assertThrows(IllegalArgumentException.class,
                () -> new OllamaLlmClient(jsonMapper, baseUrl, "gemma4:12b-it-qat", "bge-m3", "abc", "", "0", true, 30));
        assertThrows(IllegalArgumentException.class,
                () -> new OllamaLlmClient(jsonMapper, baseUrl, "gemma4:12b-it-qat", "bge-m3", "", "0", "0", true, 30));
        assertThrows(IllegalArgumentException.class,
                () -> new OllamaLlmClient(jsonMapper, baseUrl, "gemma4:12b-it-qat", "bge-m3", "", "", "-2", true, 30));
    }

    private static void reply(com.sun.net.httpserver.HttpExchange exchange, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (var out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
