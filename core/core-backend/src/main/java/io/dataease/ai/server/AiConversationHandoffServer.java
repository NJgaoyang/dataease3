package io.dataease.ai.server;

import io.dataease.ai.engine.conversation.AiConversationManage;
import io.dataease.enterprise.security.EnterpriseEndpointAccess;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/ai/conversation-handoff")
@EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
public class AiConversationHandoffServer {
    private final AiConversationManage manage;
    public AiConversationHandoffServer(AiConversationManage manage){this.manage=manage;}
    public record Request(@NotBlank @Size(max=100) String sessionId,
                          @NotBlank @Size(max=100) String executionId,
                          @AssertTrue boolean consent){}
    @PostMapping
    public AiConversationManage.HandoffTicket create(@Valid @RequestBody Request request){
        return manage.createHandoff(request.sessionId(),request.executionId());
    }
}
