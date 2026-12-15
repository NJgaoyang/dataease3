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
    @PostMapping("/drill")
    public io.dataease.ai.scene.report.AiReportPreviewService.Preview drill(@RequestBody AiReportCombinationCanvasService.Drill input) throws Exception{
        return service.drill(input);
    }
    @PostMapping(value="/export",produces="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    public org.springframework.http.ResponseEntity<byte[]> export(@RequestBody AiReportCombinationCanvasService.Read input) throws Exception{
        return org.springframework.http.ResponseEntity.ok()
                .header("Content-Disposition","attachment; filename=combination.xlsx")
                .header("Cache-Control","no-store")
                .body(service.export(input));
    }
}
