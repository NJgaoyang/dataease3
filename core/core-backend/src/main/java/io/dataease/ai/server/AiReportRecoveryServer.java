package io.dataease.ai.server;

import io.dataease.ai.engine.conversation.AiConversationManage;
import io.dataease.enterprise.security.EnterpriseEndpointAccess;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** POST keeps opaque attempt keys out of request URLs and access logs. */
@RestController
@EnterpriseEndpointAccess
public class AiReportRecoveryServer {
    private final AiConversationManage conversations;

    public AiReportRecoveryServer(AiConversationManage conversations) {
        this.conversations = conversations;
    }

    public record Lookup(@NotNull @Pattern(regexp = "report-[0-9a-f]{32}") String submissionKey,
                         @Pattern(regexp = "[0-9a-f]{32}") String retryKey) {}

    @PostMapping("/ai/report/execution/lookup")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public AiConversationManage.ReportExecution lookup(@Valid @RequestBody Lookup request) {
        return conversations.reportExecution(request.submissionKey(), request.retryKey());
    }
}
