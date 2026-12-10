package io.dataease.ai.server;

import io.dataease.ai.engine.conversation.AiConversationScene;
import io.dataease.ai.engine.runtime.AiRuntimeManage;
import io.dataease.ai.scene.report.AiReportCreateScene;
import io.dataease.ai.scene.report.AiReportDraftService;
import io.dataease.enterprise.security.EnterpriseEndpointAccess;
import jakarta.validation.Valid;
import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.security.identity.AiIdentityScope;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/ai/report")
@EnterpriseEndpointAccess
public class AiReportServer {
    private final AiAccess access;
    private final AiRuntimeManage runtime;
    private final AiReportCreateScene scene;
    private final AiReportDraftService drafts;
    public AiReportServer(AiAccess access,AiRuntimeManage runtime,AiReportCreateScene scene,AiReportDraftService drafts) {
        this.access=access;this.runtime=runtime;this.scene=scene;this.drafts=drafts;
    }
    @GetMapping("/datasets")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public List<AiConversationScene.Resource> datasets() {
        var owner=access.capture();
        return access.withAcceptedUsage(access.acceptUsage(owner),()->new AiIdentityScope(access).call(owner,()->{
            runtime.usageRevision(owner);
            return scene.resources();
        }));
    }
    @PostMapping("/drafts")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public String createDraft(@Valid @RequestBody AiReportDraftService.Create input) throws Exception {
        return drafts.create(input);
    }
}
