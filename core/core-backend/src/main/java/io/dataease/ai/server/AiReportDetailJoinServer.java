package io.dataease.ai.server;

import io.dataease.ai.scene.report.AiReportDetailJoinService;
import io.dataease.enterprise.security.EnterpriseEndpointAccess;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/ai/report/detail-join")
@EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
public class AiReportDetailJoinServer {
    private final AiReportDetailJoinService joins;
    public AiReportDetailJoinServer(AiReportDetailJoinService joins){this.joins=joins;}
    @PostMapping
    public AiReportDetailJoinService.Result join(@Valid @RequestBody AiReportDetailJoinService.Request input) throws Exception{
        return joins.join(input);
    }
}
