package io.dataease.ai.configuration;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.dataease.ai.dao.entity.CoreAiModel;
import io.dataease.ai.security.credential.AiSecrets;
import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.security.identity.AiDeploymentMode;
import io.dataease.ai.support.AiErrors;
import io.dataease.api.ai.config.AiConfigDtos.Candidate;
import io.dataease.testutil.MessageSourceTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiFallbackProofTest extends MessageSourceTestSupport {
    @Test void requiresASeparateSignedProbeAndBindsAddressCredentialVisionAndRevision() {
        var config = new AiConfigurationManage(mock(PlatformTransactionManager.class));
        var access = mock(AiAccess.class);
        var identity = new AiAccess.Identity(7L, 8L, null,
                new AiDeploymentMode.State(AiDeploymentMode.Mode.COMMUNITY_RBAC, "1"), "family");
        when(access.identity()).thenReturn(AiAccess.binding(identity));
        var secrets = new AiSecrets("fixture:" + Base64.getEncoder().encodeToString(new byte[32]),
                "fixture", new ObjectMapper());
        ReflectionTestUtils.setField(config, "access", access);
        ReflectionTestUtils.setField(config, "secrets", secrets);
        var primary = new AiConfigurationManage.Connection(1L, 1L, "OPENAI_COMPATIBLE",
                "https://example.invalid/v1", "fixture", "primary");
        var alternate = AiConfigurationManage.fallback(primary, " standby ");
        assertEquals(primary.key(), alternate.key());
        assertEquals(primary.url(), alternate.url());
        assertEquals(primary.id(), alternate.id());
        assertEquals("standby", alternate.identifier());
        assertThrows(AiErrors.Failure.class, () -> AiConfigurationManage.fallback(primary, "PRIMARY"));
        var model = new CoreAiModel();
        model.setValidatedRevision(1L);
        var request = new Candidate();
        request.setFallbackIdentifier("standby");
        assertThrows(AiErrors.Failure.class, () -> apply(config, model, request, primary));
        request.setFallbackTestProof(config.testProof(primary, "MAX_TOKENS", identity));
        assertThrows(AiErrors.Failure.class, () -> apply(config, model, request, primary));
        request.setFallbackTestProof(config.fallbackProof(primary, "standby", "MAX_TOKENS", false, identity));
        request.setFallbackVision(true);
        assertThrows(AiErrors.Failure.class, () -> apply(config, model, request, primary));
        request.setFallbackVision(false);
        request.setFallbackIdentifier("different");
        assertThrows(AiErrors.Failure.class, () -> apply(config, model, request, primary));
        request.setFallbackIdentifier("standby");
        for (var changed : java.util.List.of(
                new AiConfigurationManage.Connection(1L, 1L, primary.provider(), primary.url(), "changed", "primary"),
                new AiConfigurationManage.Connection(1L, 1L, primary.provider(), "https://other.invalid", primary.key(), "primary"),
                new AiConfigurationManage.Connection(1L, 2L, primary.provider(), primary.url(), primary.key(), "primary"))) {
            assertThrows(AiErrors.Failure.class, () -> apply(config, model, request, changed));
        }
        assertNull(model.getFallbackIdentifier());
        apply(config, model, request, primary);
        assertEquals("standby", model.getFallbackIdentifier());
        assertEquals(2L, model.getConfigRevision());
        assertEquals(model.getConfigRevision(), model.getValidatedRevision());
        apply(config, model, new Candidate(), primary);
        assertEquals("standby", model.getFallbackIdentifier());
        request.setFallbackIdentifier("");
        apply(config, model, request, primary);
        assertNull(model.getFallbackIdentifier());
        assertFalse(model.getFallbackVision());
    }

    private static void apply(AiConfigurationManage config, CoreAiModel model, Candidate request,
                              AiConfigurationManage.Connection primary) {
        ReflectionTestUtils.invokeMethod(config, "updateFallback", model, request, primary, false);
    }
}
