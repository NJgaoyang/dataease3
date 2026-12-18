package io.dataease.ai.server;

import io.dataease.ai.engine.conversation.AiConversationScene;
import io.dataease.ai.engine.runtime.AiRuntimeManage;
import io.dataease.ai.scene.report.AiReportCreateScene;
import io.dataease.ai.scene.report.AiReportDatasetRanker;
import io.dataease.ai.scene.report.AiReportDraftService;
import io.dataease.ai.scene.report.AiReportPreviewService;
import io.dataease.ai.scene.report.AiReportCompareService;
import io.dataease.ai.scene.report.AiReportHistoryService;
import io.dataease.ai.scene.report.AiReportAnalysisRegistry;
import io.dataease.ai.support.AiErrors;
import io.dataease.ai.engine.conversation.AiConversationManage;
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
    private final AiReportPreviewService previews;
    private final AiReportHistoryService history;
    private final AiReportAnalysisRegistry analysis;
    private final AiReportCompareService comparisons;
    public AiReportServer(AiAccess access,AiRuntimeManage runtime,AiReportCreateScene scene,AiReportDraftService drafts,AiReportPreviewService previews,AiReportHistoryService history,AiReportAnalysisRegistry analysis,AiReportCompareService comparisons) {
        this.access=access;this.runtime=runtime;this.scene=scene;this.drafts=drafts;this.previews=previews;this.history=history;this.analysis=analysis;this.comparisons=comparisons;
    }
    @GetMapping("/availability")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public java.util.Map<String,Boolean> availability() {
        try {
            var owner=access.capture();
            runtime.usageRevision(owner);
            scene.requireUsage();
            return java.util.Map.of("available",true);
        } catch (io.dataease.exception.DEException denied) {
            return java.util.Map.of("available",false);
        }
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
    public record RecommendRequest(@jakarta.validation.constraints.NotBlank
                                   @jakarta.validation.constraints.Size(max=3500) String question) {}
    @PostMapping("/datasets/recommend")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public List<io.dataease.ai.scene.report.AiReportDatasetRanker.Match> recommend(@Valid @RequestBody RecommendRequest request) {
        var owner=access.capture();
        return access.withAcceptedUsage(access.acceptUsage(owner),()->new AiIdentityScope(access).call(owner,()->{
            runtime.usageRevision(owner);
            return scene.recommend(request.question());
        }));
    }
    public record RecommendPageRequest(
            @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max=3500) String question,
            @jakarta.validation.constraints.NotNull @jakarta.validation.constraints.Size(min=1, max=AiReportDatasetRanker.PAGE_SIZE)
            List<String> datasetIds,
            @jakarta.validation.constraints.Pattern(regexp="0|[1-9][0-9]{0,18}") String revision) {}

    @PostMapping("/datasets/recommend-page")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public AiReportDatasetRanker.Page recommendPage(@Valid @RequestBody RecommendPageRequest request) {
        var owner = access.capture();
        return access.withAcceptedUsage(access.acceptUsage(owner), () -> new AiIdentityScope(access).call(owner, () -> {
            runtime.usageRevision(owner);
            return scene.recommendPage(request.question(), request.datasetIds(), request.revision());
        }));
    }
    @GetMapping("/compare/fields/{datasetId}")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public List<AiReportCompareService.Field> comparisonFields(@PathVariable String datasetId){
        return comparisons.fields(datasetId);
    }
    @PostMapping("/compare")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public AiReportCompareService.Result compare(@Valid @RequestBody AiReportCompareService.Request input) throws Exception {
        return comparisons.compare(input);
    }
    @PostMapping("/compare/group")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public AiReportCompareService.GroupResult groupCompare(@Valid @RequestBody AiReportCompareService.GroupRequest input) throws Exception {
        return comparisons.group(input);
    }
    @PostMapping("/compare/combination")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public AiReportCompareService.CombinationResult combine(@Valid @RequestBody AiReportCompareService.CombinationRequest input) throws Exception {
        return comparisons.combine(input);
    }
    @PostMapping("/drafts")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public String createDraft(@Valid @RequestBody AiReportDraftService.Create input) throws Exception {
        return drafts.create(input);
    }

    @PostMapping("/field-labels")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public java.util.Map<String,java.util.Map<String,String>> fieldLabels(@Valid @RequestBody AiReportDraftService.Create proposal) {
        return drafts.fieldLabels(proposal);
    }

    @PostMapping("/preview")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public AiReportPreviewService.Preview preview(@Valid @RequestBody AiReportPreviewService.Request request) throws Exception {
        return previews.preview(request);
    }

    @PostMapping("/validate-calculation")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public java.util.Map<String,String> validateCalculation(@Valid @RequestBody AiReportPreviewService.Request request) throws Exception {
        drafts.validateCalculation(request);
        return java.util.Map.of("status","SQL_VALIDATED");
    }

    public record EditorRequest(@Valid @jakarta.validation.constraints.NotNull AiReportDraftService.Create proposal,
                                @jakarta.validation.constraints.NotBlank String targetId, String replaceId) {}

    @PostMapping("/editor-patch")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public AiReportDraftService.EditorPatch editorPatch(@Valid @RequestBody EditorRequest request) throws Exception {
        return drafts.prepareEditorPatch(request.proposal(),request.targetId(),request.replaceId());
    }

    @PostMapping("/editor-metrics")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public AiReportDraftService.MetricPatch editorMetrics(@Valid @RequestBody EditorRequest request) throws Exception{
        return drafts.prepareMetricExtension(request.proposal(),request.targetId(),request.replaceId());
    }

    public record EditorLayoutRequest(@jakarta.validation.constraints.NotBlank String targetId) {}
    @PostMapping("/editor-layout/check")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public void checkEditorLayout(@Valid @RequestBody EditorLayoutRequest request) {
        scene.requireUsage();
        drafts.checkEditorLayout(request.targetId());
    }

    public record EditorChartRequest(@jakarta.validation.constraints.NotBlank String targetId,
                                     @jakarta.validation.constraints.NotBlank String chartId) {}
    @PostMapping("/editor-chart/check")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public void checkEditorChart(@Valid @RequestBody EditorChartRequest request) {
        scene.requireUsage();
        drafts.checkEditorChart(request.targetId(),request.chartId());
    }

    public record ArchiveRequest(@jakarta.validation.constraints.NotBlank
                                 @jakarta.validation.constraints.Size(max=100) String sessionId, Boolean includePlan) {
        public ArchiveRequest(String sessionId) { this(sessionId,null); }
    }
    @PostMapping("/history")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public String saveHistory(@Valid @RequestBody ArchiveRequest request){return history.save(request.sessionId(),Boolean.TRUE.equals(request.includePlan()));}
    @GetMapping("/history")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public List<AiReportHistoryService.Summary> history(){return history.list();}
    @GetMapping("/history/{id}")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public AiConversationManage.ReportArchive readHistory(@PathVariable String id){return history.read(id);}
    public record ResumeRequest(@jakarta.validation.constraints.NotBlank
                                @jakarta.validation.constraints.Size(max=100) String editorId) {}
    @PostMapping("/history/{id}/resume")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public io.dataease.api.ai.conversation.AiConversationDtos.Session resumeHistory(
            @PathVariable String id,@Valid @RequestBody ResumeRequest request) {
        return history.resume(id,request.editorId());
    }
    @DeleteMapping("/history/{id}")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public void deleteHistory(@PathVariable String id){history.delete(id);}

    public record AnalysisRequest(@Valid @jakarta.validation.constraints.NotNull AiReportPreviewService.Request query,
                                  boolean consent) {}
    public record AnalysisReference(String key,String datasetId) {}
    @PostMapping("/analysis")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public AnalysisReference analysis(@Valid @RequestBody AnalysisRequest request) throws Exception {
        if(!request.consent())throw AiErrors.error("invalid");
        var owner=access.capture();
        var proposal=drafts.verify(request.query().proposal());
        int index=request.query().chartIndex();
        if(index<0||index>=proposal.reportPlan().charts().size()||proposal.reportPlan().charts().get(index).metrics().isEmpty())
            throw AiErrors.error("invalid");
        var chart=proposal.reportPlan().charts().get(index);
        String dataset=chart.datasetId()==null?proposal.resourceId():chart.datasetId();
        String revision=scene.evidenceRevision(dataset);
        // Execute fresh, bounded native query in this HTTP request. Never trust rows supplied by a client.
        var evidence=previews.preview(request.query());
        drafts.verify(request.query().proposal());
        if(!revision.equals(scene.evidenceRevision(dataset))||!owner.equals(access.capture()))
            throw AiErrors.error("scope_changed");
        io.dataease.enterprise.security.JdbcQueryCancellation.requireNotCancelled();
        return new AnalysisReference(analysis.register(owner,dataset,revision,evidence),dataset);
    }
}
