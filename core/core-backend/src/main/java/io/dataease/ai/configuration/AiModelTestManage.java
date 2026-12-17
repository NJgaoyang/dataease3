package io.dataease.ai.configuration;

import io.dataease.ai.engine.runtime.AiTransport;
import io.dataease.ai.engine.runtime.AiToolProtocol;
import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.support.AiErrors;

import io.dataease.api.ai.config.AiConfigDtos.*;
import org.springframework.ai.chat.prompt.*;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.ResponseFormat;
import org.springframework.stereotype.Component;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;

@Component
public class AiModelTestManage {
    private final AiConfigurationManage configuration;
    private final AiTransport transport;
    private final AiAccess access;
    private final ObjectMapper json;
    public AiModelTestManage(AiConfigurationManage configuration, AiTransport transport, AiAccess access, ObjectMapper json) {
        this.configuration = configuration; this.transport = transport; this.access = access; this.json = json;
    }
    public List<String> discover(Candidate candidate) {
        var connection = configuration.candidate(candidate, false);
        var settings = configuration.setting();
        return transport.discover(connection, settings, System.currentTimeMillis() + settings.getRequestTimeoutSeconds() * 1000L, configuration.maintenanceCheck(connection, candidate));
    }
    /** Explicit administrator probe: random synthetic color, no business data and no saved-configuration changes. */
    public TestResult testVision(Candidate candidate) {
        return probeTool(candidate, false);
    }

    private TestResult probeTool(Candidate candidate, boolean fallback) {
        var primary = configuration.candidate(candidate, true);
        var connection = fallback ? AiConfigurationManage.fallback(primary, candidate.getFallbackIdentifier()) : primary;
        boolean vision = !fallback || Boolean.TRUE.equals(candidate.getFallbackVision());
        String parameter = fallback ? configuration.fallbackParameter(candidate, primary) : "MAX_TOKENS";
        var settings = configuration.setting();
        long deadline = System.currentTimeMillis() + settings.getRequestTimeoutSeconds() * 1000L;
        AiAccess.Identity owner = access.configurationIdentity();
        Runnable recheck = configuration.maintenanceCheck(primary, candidate, owner);
        try {
            var colors = List.of("red", "green", "blue", "yellow");
            int index = java.util.concurrent.ThreadLocalRandom.current().nextInt(colors.size());
            var definition = new AiToolProtocol.Definition("report_vision_probe",
                    vision ? "Report the dominant color of the supplied image." : "Report the supplied color.",
                    Map.of("color", "Exactly one of red, green, blue, yellow"), AiToolProtocol.RetrySafety.READ_ONLY);
            var question = vision
                    ? new AiToolProtocol.Message("user", "What is the dominant color in this image?", List.of(),
                            null, colorSwatch(index))
                    : AiToolProtocol.Message.text("user", "The color is " + colors.get(index) + ".");
            var input = new AiToolProtocol.Input(List.of(
                    AiToolProtocol.Message.text("system", "Call report_vision_probe exactly once with the supplied color. Do not answer in prose."),
                    question), List.of(definition));
            var payload = AiToolProtocol.payload(input);
            // Mirror the foreground report request, including usage frames where supported.
            payload.putObject("stream_options").put("include_usage", true);
            payload.put("model", connection.identifier()).put("stream", true).put("n", 1);
            int probeTokens = settings.getMaxOutputTokens() > 0 ? Math.min(4096, settings.getMaxOutputTokens()) : 4096;
            payload.put("MAX_COMPLETION_TOKENS".equals(parameter) ? "max_completion_tokens" : "max_tokens", probeTokens);
            AiToolProtocol.Call call;
            try { call = transport.probeVisionTool(connection, settings, payload, deadline, recheck); }
            catch (AiErrors.Failure failure) {
                if (fallback || !"max_tokens_unsupported".equals(failure.safeCode())) throw failure;
                payload.remove("max_tokens"); payload.put("max_completion_tokens", probeTokens);
                call = transport.probeVisionTool(connection, settings, payload, deadline, recheck);
            }
            if (!definition.name().equals(call.name())
                    || !colors.get(index).equalsIgnoreCase(AiToolProtocol.arguments(definition, call).get("color").strip()))
                throw AiErrors.error("response_invalid");
            recheck.run();
            String proof = fallback
                    ? configuration.fallbackProof(primary, connection.identifier(), parameter, vision, owner) : null;
            return new TestResult(true, true, null, proof);
        } catch (Exception failure) {
            String code = AiErrors.code(failure);
            if ("forbidden".equals(code) || "conflict".equals(code)) throw AiErrors.error(code);
            return new TestResult(false, false, code, null);
        }
    }
    private static String colorSwatch(int index) throws java.io.IOException {
        var paint = List.of(java.awt.Color.RED, java.awt.Color.GREEN, java.awt.Color.BLUE, java.awt.Color.YELLOW).get(index);
        var image = new java.awt.image.BufferedImage(128, 128, java.awt.image.BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        try { graphics.setColor(paint); graphics.fillRect(0, 0, 128, 128); }
        finally { graphics.dispose(); }
        var bytes = new java.io.ByteArrayOutputStream();
        try (var output = new javax.imageio.stream.MemoryCacheImageOutputStream(bytes)) {
            if (!javax.imageio.ImageIO.write(image, "jpeg", output)) throw AiErrors.error("invalid");
            output.flush();
        }
        return "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(bytes.toByteArray());
    }

    public TestResult test(Candidate candidate, boolean savedSummary) {
        if (!savedSummary && Boolean.TRUE.equals(candidate.getFallbackProbe())) return probeTool(candidate, true);
        var connection = configuration.candidate(candidate, true);
        var settings = configuration.setting(); long started = System.currentTimeMillis();
        long deadline = started + settings.getRequestTimeoutSeconds() * 1000L;
        AiAccess.Identity identity = access.configurationIdentity();
        Runnable recheck = configuration.maintenanceCheck(connection, candidate, identity);
        boolean basic = false, structured = false;
        String parameter = "MAX_TOKENS";
        // Capability negotiation uses a bounded synthetic probe even when runtime requests follow the model.
        int probeTokens = settings.getMaxOutputTokens() > 0 ? settings.getMaxOutputTokens() : 4096;
        try {
            OpenAiChatOptions options = OpenAiChatOptions.builder().model(connection.identifier()).maxTokens(probeTokens).internalToolExecutionEnabled(false).build();
            try {
                transport.call(connection, settings, new Prompt("Reply with the word OK.", options), false, deadline, recheck);
            } catch (AiErrors.Failure failure) {
                if (!"max_tokens_unsupported".equals(failure.safeCode())) throw failure;
                // 仅明确参数不支持时有限协商一次，非通用重试；每次实际 HTTP 仍独立准入和鉴权。
                parameter = "MAX_COMPLETION_TOKENS";
                options.setMaxTokens(null); options.setMaxCompletionTokens(probeTokens);
                transport.call(connection, settings, new Prompt("Reply with the word OK.", options), false, deadline, recheck);
            }
            basic = true;
            // OpenAI 兼容不等于支持原生 JSON Schema；使用 JSON 模式并由 DE 严格校验结构。
            options.setResponseFormat(ResponseFormat.builder().type(ResponseFormat.Type.JSON_OBJECT).build());
            var result = transport.call(connection, settings, new Prompt("Return only this JSON object, with exactly one boolean field and no extra text: {\"ok\":true}", options), false, deadline, recheck);
            com.fasterxml.jackson.databind.JsonNode parsed;
            try {
                parsed = json.reader().with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                        .readTree(result.getResult().getOutput().getText());
            } catch (com.fasterxml.jackson.core.JsonProcessingException invalidJson) { throw AiErrors.error("response_invalid"); }
            if (!parsed.isObject() || parsed.size() != 1 || !parsed.path("ok").isBoolean() || !parsed.path("ok").asBoolean()) throw AiErrors.error("response_invalid");
            structured = true;
            recheck.run();
            // 行内测试只更新摘要；可能更新连接版本，不签发编辑保存凭证。
            String proof = savedSummary ? null : configuration.testProof(connection, parameter, identity);
            if (savedSummary) configuration.testSummary(connection, true, started, null, parameter);
            return new TestResult(true, true, null, proof);
        } catch (Exception e) {
            String code = AiErrors.code(e);
            if ("forbidden".equals(code) || "conflict".equals(code)) throw AiErrors.error(code);
            if (savedSummary) configuration.testSummary(connection, false, started, code, parameter);
            return new TestResult(basic, structured, code, null);
        }
    }
}
