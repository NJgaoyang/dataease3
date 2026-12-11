package io.dataease.ai.server;

import io.dataease.ai.scene.report.AiReportCombinationCanvasService;
import io.dataease.enterprise.security.EnterpriseEndpointAccess;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/ai/report/combination-canvas")
@EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
public class AiReportCombinationCanvasServer {
    private final AiReportCombinationCanvasService service;
    public AiReportCombinationCanvasServer(AiReportCombinationCanvasService service){this.service=service;}
    @PostMapping("/stage/{canvasId}")
    public io.dataease.ai.scene.report.AiReportDraftService.EditorPatch stage(@PathVariable String canvasId,
            @RequestBody AiReportCombinationCanvasService.Stage input){return service.stage(canvasId,input);}
    @PostMapping("/query")
    public AiReportCombinationCanvasService.Saved query(@RequestBody AiReportCombinationCanvasService.Read input) throws Exception{
        return service.query(input);
    }
}
