package io.dataease.ai.server;

import io.dataease.ai.engine.conversation.AiConversationManage;
import io.dataease.ai.scene.report.AiReportHistoryService;
import io.dataease.enterprise.security.EnterpriseEndpointAccess;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@EnterpriseEndpointAccess
public class AiReportCheckpointServer {
    private final AiReportHistoryService history;

    public AiReportCheckpointServer(AiReportHistoryService history) {
        this.history = history;
    }

    public record Consent(@NotNull @Valid AiReportRecoveryServer.Lookup task, @AssertTrue boolean consent) {}

    @PostMapping("/ai/report/execution/checkpoint")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public void save(@Valid @RequestBody Consent request) {
        history.saveCheckpoint(request.task().submissionKey(), request.task().retryKey());
    }

    @PostMapping("/ai/report/execution/recover-preview")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public AiConversationManage.RestoredPreview recover(@Valid @RequestBody AiReportRecoveryServer.Lookup task) {
        return history.restoreCheckpoint(task.submissionKey(), task.retryKey());
    }
}
