package io.dataease.ai.engine.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.dataease.ai.configuration.AiConfigurationManage;
import io.dataease.ai.dao.entity.CoreAiModel;
import io.dataease.ai.dao.entity.CoreAiSetting;
import io.dataease.ai.support.AiErrors;
import io.dataease.testutil.MessageSourceTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiModelFailoverTest extends MessageSourceTestSupport {
    private static CoreAiSetting settings(int retries) {
        var settings = new CoreAiSetting();
        settings.setRecoveryInitialDelayMillis(100);
        settings.setRecoveryAttemptRetries(retries);
        settings.setRecoveryStepRetries(retries);
        return settings;
    }

    private static AiRecovery route(CoreAiSetting settings, boolean image, boolean vision) {
        var recovery = new AiRecovery(settings);
        var model = new CoreAiModel();
        model.setModelIdentifier("primary");
        model.setFallbackIdentifier("standby");
        model.setFallbackVision(vision);
        recovery.enableStandby(model, image);
        return recovery;
    }

    private static String retry(AiRecovery recovery, String reason, boolean delivered) {
        var sends = new AtomicInteger();
        return recovery.execute("MODEL", System.currentTimeMillis() + 5000, () -> {}, () -> delivered,
                () -> {}, () -> {
                    if (sends.getAndIncrement() == 0) throw AiErrors.error(reason);
                    return recovery.routedIdentifier("primary");
                });
    }

    @Test void retryIsBoundedAndCannotChangeAfterAnAcceptedModelStepOrTool() {
        var recovery = route(settings(1), false, false);
        assertEquals("standby", retry(recovery, "provider_rate_limit", false));
        assertEquals(1, recovery.progress().technicalRetries());
        assertThrows(AiErrors.Failure.class, () -> retry(recovery, "provider_unavailable", false));
        assertEquals("standby", recovery.routedIdentifier("primary"));
        for (String step : List.of("TOOL", "MODEL")) {
            var after = route(settings(1), false, false);
            after.execute(step, System.currentTimeMillis() + 5000, () -> {}, () -> false, () -> {}, () -> true);
            assertEquals("primary", retry(after, "provider_unavailable", false));
        }
        assertEquals("primary", retry(route(settings(1), false, false), "connection_failed", false));
        assertEquals("primary", retry(new AiRecovery(settings(1)), "provider_unavailable", false));
    }

    @Test void excludesPartialOutputPermanentErrorsAndUnapprovedImages() {
        for (String code : List.of("forbidden", "cancelled", "provider_authentication", "provider_balance",
                "timeout", "response_invalid", "scope_changed", "unsupported")) {
            var recovery = route(settings(1), false, false);
            assertThrows(AiErrors.Failure.class, () -> retry(recovery, code, false));
            assertEquals("primary", recovery.routedIdentifier("primary"));
        }
        assertThrows(AiErrors.Failure.class,
                () -> retry(route(settings(0), false, false), "provider_unavailable", false));
        assertThrows(AiErrors.Failure.class,
                () -> retry(route(settings(1), false, false), "provider_unavailable", true));
        assertEquals("primary", retry(route(settings(1), true, false), "provider_unavailable", false));
        assertEquals("standby", retry(route(settings(1), true, true), "provider_unavailable", false));
    }

    @Test void actualToolRetryUsesOneEndpointAndRechecksAdmissionAndInputSize() throws Exception {
        var json = new ObjectMapper();
        var requests = new CopyOnWriteArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            try {
                requests.add(json.readTree(exchange.getRequestBody()).path("model").asText());
                if (requests.size() == 1) {
                    exchange.sendResponseHeaders(503, -1);
                    return;
                }
                var response = ("data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"ok\"},"
                        + "\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n").getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", MediaType.TEXT_EVENT_STREAM_VALUE);
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
            } finally {
                exchange.close();
            }
        });
        var admission = mock(AiAdmission.class);
        var permit = mock(AiAdmission.Permit.class);
        var settings = settings(1);
        when(admission.acquireCurrent(eq(false), anyLong())).thenReturn(permit);
        var done = new CompletableFuture<AiToolProtocol.Step>();
        var recovery = route(settings, false, false);
        var connection = new AiConfigurationManage.Connection(1L, 1L, "OPENAI_COMPATIBLE",
                "http://127.0.0.1:" + server.getAddress().getPort() + "/v1", "synthetic", "primary");
        var budget = new AiToolProtocol.Budget(128);
        var payload = json.createObjectNode().put("model", "primary").put("stream", true);
        var transport = new AiTransport(new AiOutboundPolicy(), admission, json);
        server.start();
        try (var stream = transport.toolStream(false, true)) {
            stream.start(connection, settings, payload, System.currentTimeMillis() + 10000,
                    budget.allocate(), budget, () -> {}, () -> {}, ignored -> {},
                    done::complete, done::completeExceptionally, recovery);
            assertEquals("ok", done.get(10, TimeUnit.SECONDS).text());
            assertEquals(List.of("primary", "standby"), requests);
            verify(admission, times(2)).acquireCurrent(eq(false), anyLong());
            verify(permit, times(2)).close();
            var image = json.createObjectNode().put("model", "primary");
            image.putArray("messages").addObject().putArray("content");
            assertThrows(AiErrors.Failure.class, () -> AiTransport.routeToolPayload(image, recovery, 0));
            var limited = json.createObjectNode().put("model", "a");
            int chars = limited.toString().length();
            assertThrows(AiErrors.Failure.class, () -> AiTransport.routeToolPayload(limited, recovery, chars));
        } finally {
            transport.close();
            server.stop(0);
        }
    }
}
