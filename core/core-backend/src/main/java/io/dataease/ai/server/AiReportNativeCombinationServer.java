package io.dataease.ai.server;

import io.dataease.ai.scene.report.AiReportNativeCombinationService;
import io.dataease.enterprise.security.EnterpriseEndpointAccess;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/ai/report/compare")
@EnterpriseEndpointAccess
public class AiReportNativeCombinationServer {
    private final AiReportNativeCombinationService combinations;
    public AiReportNativeCombinationServer(AiReportNativeCombinationService combinations) {
        this.combinations=combinations;
    }

    @PostMapping("/native-combination")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public AiReportNativeCombinationService.Result prepare(
            @Valid @RequestBody AiReportNativeCombinationService.Request request,
            @RequestParam(name = "stage", defaultValue = "false") boolean stage) throws Exception {
        return combinations.prepare(request, stage);
    }
}
