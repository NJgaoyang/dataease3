package io.dataease.ai.configuration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.dataease.ai.dao.entity.CoreAiSetting;
import io.dataease.ai.engine.runtime.AiAdmission;
import io.dataease.ai.engine.runtime.AiOutboundPolicy;
import io.dataease.ai.engine.runtime.AiTransport;
import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.support.AiErrors;
import io.dataease.api.ai.config.AiConfigDtos.Candidate;
import io.dataease.api.ai.config.AiConfigDtos.TestResult;
import io.dataease.testutil.MessageSourceTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.awt.Color;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** No live provider, saved model, database or outbound user content. */
class AiModelVisionProbeTest extends MessageSourceTestSupport {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static String color(JsonNode input) throws IOException {
        var url = input.at("/messages/1/content/1/image_url/url").asText();
        var bytes = Base64.getDecoder().decode(url.substring("data:image/jpeg;base64,".length()));
        var image = javax.imageio.ImageIO.read(new ByteArrayInputStream(bytes));
        var pixel = new Color(image.getRGB(64, 64));
        if (pixel.getRed() > 160) return pixel.getGreen() > 160 ? "yellow" : "red";
        return pixel.getGreen() > 160 ? "green" : "blue";
    }

    private static String stream(String color) throws IOException {
        var first = Map.of("index", 0, "id", "probe-call", "type", "function",
                "function", Map.of("name", "report_vision_probe", "arguments", "{\"color\":\""));
        var last = Map.of("index", 0, "function", Map.of("arguments", color + "\"}"));
        return "data: " + JSON.writeValueAsString(Map.of("choices", List.of(
                Map.of("index", 0, "delta", Map.of("tool_calls", List.of(first)))))) + "\n\n"
                + "data: " + JSON.writeValueAsString(Map.of("choices", List.of(
                Map.of("index", 0, "delta", Map.of("tool_calls", List.of(last)), "finish_reason", "tool_calls"))))
                + "\n\ndata: {\"choices\":[],\"usage\":{\"prompt_tokens\":32,\"completion_tokens\":12}}\n\n"
                + "data: [DONE]\n\n";
    }

    private record Reply(int status, MediaType media, String body) {}
    @FunctionalInterface
    private interface Fixture { Reply reply(JsonNode request) throws IOException; }

    private TestResult probe(List<JsonNode> requests, Fixture fixture, Runnable recheck) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            try {
                var input = JSON.readTree(exchange.getRequestBody().readAllBytes());
                requests.add(input);
                var reply = fixture.reply(input);
                var body = reply.body().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", reply.media().toString());
                exchange.sendResponseHeaders(reply.status(), body.length);
                exchange.getResponseBody().write(body);
            } finally {
                exchange.close();
            }
        });
        var candidate = new Candidate();
        var connection = new AiConfigurationManage.Connection(1L, 1L, "OPENAI_COMPATIBLE",
                "http://127.0.0.1:" + server.getAddress().getPort() + "/v1", "synthetic", "fixture");
        var settings = new CoreAiSetting();
        settings.setMaxOutputTokens(200);
        settings.setRequestTimeoutSeconds(10);
        var admission = mock(AiAdmission.class);
        var permit = mock(AiAdmission.Permit.class);
        when(admission.acquire(eq(settings), eq(false), anyLong())).thenReturn(permit);
        var access = mock(AiAccess.class);
        var owner = new AiAccess.Identity(7L, 8L, null, null);
        when(access.configurationIdentity()).thenReturn(owner);
        var configuration = mock(AiConfigurationManage.class);
        when(configuration.setting()).thenReturn(settings);
        when(configuration.candidate(candidate, true)).thenReturn(connection);
        when(configuration.maintenanceCheck(connection, candidate, owner)).thenReturn(recheck);
        var transport = new AiTransport(new AiOutboundPolicy(), admission, JSON);
        server.start();
        try {
            return new AiModelTestManage(configuration, transport, access, JSON).testVision(candidate);
        } finally {
            transport.close();
            server.stop(0);
            verify(permit, times(requests.size())).close();
        }
    }

    @Test
    void acceptsFragmentedToolArgumentsAndUsageAndNegotiatesOnlyTheTokenParameter() throws Exception {
        var requests = new CopyOnWriteArrayList<JsonNode>();
        var result = probe(requests, input -> input.has("max_tokens")
                ? new Reply(400, MediaType.APPLICATION_JSON,
                        "{\"error\":{\"code\":\"unsupported_parameter\",\"param\":\"max_tokens\"}}")
                : new Reply(200, MediaType.TEXT_EVENT_STREAM, stream(color(input))), () -> {});
        assertTrue(result.basic() && result.structured(), result.errorCode());
        assertNull(result.testProof());
        assertEquals(2, requests.size());
        assertEquals(200, requests.getFirst().path("max_tokens").asInt());
        assertEquals(200, requests.getLast().path("max_completion_tokens").asInt());
        assertFalse(requests.getLast().has("max_tokens"));
        assertEquals(requests.getFirst().path("messages"), requests.getLast().path("messages"));
        for (var request : requests) {
            assertTrue(request.path("stream").asBoolean());
            assertTrue(request.at("/stream_options/include_usage").asBoolean());
            assertEquals("fixture", request.get("model").asText());
            assertEquals("report_vision_probe", request.at("/tools/0/function/name").asText());
        }
    }

    @Test
    void rejectsPlainJsonAndIncorrectColorAndDoesNotRetryProviderOutages() throws Exception {
        var cases = List.of(
                new Reply(200, MediaType.APPLICATION_JSON, "{}"),
                new Reply(200, MediaType.TEXT_EVENT_STREAM, stream("purple")),
                new Reply(503, MediaType.APPLICATION_JSON, "{}"));
        for (var reply : cases) {
            var requests = new CopyOnWriteArrayList<JsonNode>();
            var result = probe(requests, input -> reply, () -> {});
            assertFalse(result.basic() || result.structured());
            assertNull(result.testProof());
            assertEquals(1, requests.size());
            assertEquals(reply.status() == 503 ? "provider_unavailable"
                    : reply.media().equals(MediaType.APPLICATION_JSON) ? "unsupported" : "response_invalid",
                    result.errorCode());
        }
    }

    @Test
    void changedMaintenancePermissionPreventsSending() {
        var requests = new CopyOnWriteArrayList<JsonNode>();
        var error = assertThrows(AiErrors.Failure.class, () -> probe(requests,
                input -> new Reply(200, MediaType.TEXT_EVENT_STREAM, stream(color(input))),
                () -> { throw AiErrors.error("forbidden"); }));
        assertEquals("forbidden", error.safeCode());
        assertTrue(requests.isEmpty());
    }
}
