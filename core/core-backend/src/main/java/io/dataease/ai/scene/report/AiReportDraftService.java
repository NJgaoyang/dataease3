package io.dataease.ai.scene.report;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.dataease.ai.engine.conversation.AiConversationManage;
import io.dataease.ai.engine.runtime.AiRuntimeManage;
import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.support.AiErrors;
import io.dataease.api.ai.conversation.AiConversationDtos.Application;
import io.dataease.api.ai.conversation.AiReportPlan;
import io.dataease.api.visualization.DataVisualizationApi;
import io.dataease.api.chart.ChartDataApi;
import io.dataease.api.chart.request.ChartCalcFieldValidateRequest;
import io.dataease.api.dataset.DatasetTableApi;
import io.dataease.dataset.utils.DatasetUtils;
import io.dataease.api.visualization.VisualizationLinkageApi;
import io.dataease.api.visualization.request.DataVisualizationBaseRequest;
import io.dataease.constant.AuthEnum;
import io.dataease.constant.BusiResourceEnum;
import io.dataease.dataset.manage.DatasetTableFieldManage;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.enterprise.security.JdbcQueryCancellation;
import io.dataease.enterprise.security.VisualizationResourceGuard;
import io.dataease.enterprise.service.ResourceAuthorizationService;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.extensions.view.dto.ChartFieldCompareDTO;
import io.dataease.extensions.view.dto.ChartFieldCompareCustomDTO;
import io.dataease.extensions.view.dto.FormatterCfgDTO;
import io.dataease.extensions.view.dto.ChartViewFieldDTO;
import io.dataease.extensions.view.filter.FilterTreeObj;
import io.dataease.extensions.view.filter.FilterTreeItem;
import io.dataease.resource.RootFolderCreatePermissionManage;
import io.dataease.utils.IDUtils;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.function.Supplier;

/**
 * User-confirmed application boundary. The model can only propose; this service
 * rechecks the owned completed execution and constructs fresh resource objects.
 * Appearance defaults come from the ordinary DataEase UI, not the model.
 */
@Service
public class AiReportDraftService {
    private static final ObjectMapper JSON = new ObjectMapper();
    public record Appearance(@NotNull Map<String,Object> customAttr,
                             @NotNull Map<String,Object> customStyle,
                             @NotNull Map<String,Object> senior,
                             @Size(max=32) String nativeType,
                             @Size(max=16) String nativeRender) {
        public Appearance(Map<String,Object> customAttr,Map<String,Object> customStyle,Map<String,Object> senior){
            this(customAttr,customStyle,senior,null,null);
        }
    }
    public record Create(@NotBlank @Size(max=100) String sessionId,
                         @NotBlank @Size(max=100) String executionId,
                         @NotBlank @Size(max=100) String contextVersion,
                         @NotBlank @Size(max=100) String draftVersion,
                         @NotBlank @Pattern(regexp="0|[1-9][0-9]{0,18}") String pid,
                         @NotBlank @Size(max=100000) String canvasStyleData,
                         @NotNull @Size(min=1,max=24) List<@Valid Appearance> appearances,
                         @Pattern(regexp="dashboard|dataV") String canvasType, Boolean confirmMappings, Boolean confirmUnmatched) {
        public Create(String sessionId,String executionId,String contextVersion,String draftVersion,String pid,
                      String canvasStyleData,List<Appearance> appearances,String canvasType,Boolean confirmMappings){
            this(sessionId,executionId,contextVersion,draftVersion,pid,canvasStyleData,appearances,canvasType,confirmMappings,null);
        }
        public Create(String sessionId,String executionId,String contextVersion,String draftVersion,String pid,
                      String canvasStyleData,List<Appearance> appearances,String canvasType){
            this(sessionId,executionId,contextVersion,draftVersion,pid,canvasStyleData,appearances,canvasType,null);
        }
        public Create(String sessionId,String executionId,String contextVersion,String draftVersion,String pid,
                      String canvasStyleData,List<Appearance> appearances){
            this(sessionId,executionId,contextVersion,draftVersion,pid,canvasStyleData,appearances,null);
        }
        String type(){return canvasType==null?"dashboard":canvasType;}
    }

    private final AiConversationManage conversations;
    private final AiAccess access;
    private final AiRuntimeManage runtime;
    private final DatasetTableFieldManage fields;
    private final VisualizationResourceGuard guard;
    private final ResourceAuthorizationService authorization;
    private final RootFolderCreatePermissionManage destinations;
    private final DataVisualizationApi visualization;
    private final VisualizationLinkageApi linkages;
    private final ChartDataApi charts;
    private final DatasetTableApi chartFields;
    private final AiReportQueryAdmission admission;
    @jakarta.annotation.Resource
    private AiReportFormulaCommitService formulaCommit;
    @jakarta.annotation.Resource
    private io.dataease.chart.manage.ChartViewManege chartViews;

    public AiReportDraftService(AiConversationManage conversations,AiAccess access,AiRuntimeManage runtime,
                               DatasetTableFieldManage fields,VisualizationResourceGuard guard,
                               ResourceAuthorizationService authorization,RootFolderCreatePermissionManage destinations,
                               DataVisualizationApi visualization,VisualizationLinkageApi linkages,ChartDataApi charts,DatasetTableApi chartFields,AiReportQueryAdmission admission) {
        this.conversations=conversations;this.access=access;this.runtime=runtime;this.fields=fields;
        this.guard=guard;this.authorization=authorization;this.destinations=destinations;this.visualization=visualization;this.linkages=linkages;this.charts=charts;this.chartFields=chartFields;this.admission=admission;
    }

    @Transactional(rollbackFor=Exception.class)
    public String create(Create input) throws Exception {
        authorization.lockBusinessMutation();
        var result=verify(input);
        requireUnmatchedConfirmation(input,result.reportPlan());
        if(scopedMappings(result.reportPlan())&&!Boolean.TRUE.equals(input.confirmMappings()))
            throw AiErrors.error("invalid");
        conversations.requireReportEditorBinding(input.sessionId(),null);
        var request=prepare(input,true);
        var edges=result.reportPlan().linkages();
        // Build before writing, then persist all native relations in this same transaction.
        var relations=AiReportLinkageAssembler.build(edges,request.getCanvasViewInfo());
        var generated=generatedFields(request);
        if(!generated.isEmpty()){
            try(var permit=admission.acquire(access.capture())){
                for(var field:generated)validateNativeFormula(field);
            }
            verify(input);
        }
        String saved=visualization.saveCanvas(request);
        Long canvas=parseId(saved,false);
        // Native chart and its generated field are saved in this same transaction.
        // No reusable dataset field is created; failures roll back the new report.
        for(var field:generated)chartFields.save(field);
        String content=request.getContentId();
        for(var relation:relations){
            String next=UUID.randomUUID().toString();
            relation.setDvId(canvas);
            relation.setRevision(new io.dataease.api.visualization.request.VisualizationDraftRevision(true,content,next));
            linkages.saveLinkage(relation);
            content=next;
        }
        return saved;
    }

    static void requireUnmatchedConfirmation(Create input,AiReportPlan plan){
        if(plan.design()!=null && plan.design().unmatched()!=null && !plan.design().unmatched().isEmpty()
                && !Boolean.TRUE.equals(input.confirmUnmatched())) throw AiErrors.error("invalid");
    }

    static boolean scopedMappings(AiReportPlan plan){
        return plan.charts().stream().anyMatch(c->c.datasetId()!=null)&&
                (plan.selectors()!=null&&!plan.selectors().isEmpty()||plan.linkages()!=null&&!plan.linkages().isEmpty());
    }
    static List<ChartViewFieldDTO> generatedFields(DataVisualizationBaseRequest request){
        return request.getCanvasViewInfo().values().stream().filter(v->!"VQuery".equals(v.getType()))
                .flatMap(v->v.getYAxis().stream().filter(f->Objects.equals(f.getChartId(),v.getId())&&Objects.equals(f.getExtField(),2)))
                .toList();
    }
    void validateNativeFormula(ChartViewFieldDTO field) throws Exception {
        var request=new ChartCalcFieldValidateRequest();
        request.setDatasetId(field.getDatasetGroupId());request.setChartId(field.getChartId());
        request.setOriginName(DatasetUtils.getEncode(field.getOriginName()));
        request.setParams(List.of());
        JdbcQueryCancellation.requireNotCancelled();
        try{charts.validateCalcField(request);}
        catch(Exception failure){throw AiErrors.error("invalid");}
        JdbcQueryCancellation.requireNotCancelled();
    }
    /** Metadata/SQL compilation only. Never persist temporary fields to provide a preview. */
    public void validateCalculation(AiReportPreviewService.Request input) throws Exception {
        try(var permit=admission.acquire(access.capture())){
            var prepared=prepare(input.proposal(),false);
            var views=prepared.getCanvasViewInfo().values().stream().filter(v->!"VQuery".equals(v.getType())).toList();
            if(input.chartIndex()<0||input.chartIndex()>=views.size())throw AiErrors.error("invalid");
            var view=views.get(input.chartIndex());
            var generated=generatedFields(prepared).stream().filter(f->Objects.equals(f.getChartId(),view.getId())).toList();
            if(generated.isEmpty())throw AiErrors.error("invalid");
            for(var field:generated)validateNativeFormula(field);
            verify(input.proposal());
            JdbcQueryCancellation.requireNotCancelled();
        }
    }

    public record EditorPatch(String componentData,Map<Long,ChartViewDTO> canvasViewInfo,String replaceId) {}
    private void requireEditorCanvas(Long target) {
        var canvas=guard.canvas(target,AuthEnum.MANAGE);
        if (!"dashboard".equals(canvas.getType()) || !"leaf".equals(canvas.getNodeType())
                || !Objects.equals(canvas.getOrgId(),EnterpriseIdentityContext.requireVerifiedActor().organizationId()))
            throw AiErrors.error("forbidden");
    }

    public void checkEditorLayout(String targetId) {
        runtime.verifyUsage(access.capture());
        requireEditorCanvas(parseId(targetId,false));
    }

    public void checkEditorChart(String targetId,String chartId) {
        runtime.verifyUsage(access.capture());
        Long target=parseId(targetId,false);
        Long chart=parseId(chartId,false);
        requireEditorCanvas(target);
        var identity=guard.editableChart(chart);
        if(!Objects.equals(identity.sceneId(),target)||identity.tableId()==null)throw AiErrors.error("forbidden");
    }

    /** Apply into the browser's current draft only; ordinary editor save/CAS stays authoritative. */
    public EditorPatch prepareEditorPatch(Create input, String targetId,String replaceId) throws Exception {
        Long target=parseId(targetId,false);
        requireEditorCanvas(target);
        if(!"dashboard".equals(input.type()))throw AiErrors.error("invalid");
        var result=verify(input);
        requireUnmatchedConfirmation(input,result.reportPlan());
        conversations.requireReportEditorBinding(input.sessionId(),replaceId);
        // Native relation writes are revisioned separately. Only a new report can be
        // created atomically with generated linkages; do not silently discard them.
        if(scopedMappings(result.reportPlan())||result.reportPlan().linkages()!=null&&!result.reportPlan().linkages().isEmpty())throw AiErrors.error("unsupported");
        if(replaceId!=null) {
            checkEditorChart(targetId,replaceId);
            var identity=guard.editableChart(parseId(replaceId,false));
            if(result.reportPlan().charts().stream().anyMatch(c->c.datasetId()!=null)||!Objects.equals(identity.tableId(),parseId(result.resourceId(),false))
                    || result.reportPlan().charts().size()!=1
                    || result.reportPlan().selectors()!=null&&!result.reportPlan().selectors().isEmpty())
                throw AiErrors.error("invalid");
        }
        var prepared=prepare(input,false);
        if(replaceId!=null)retainChartIdentity(prepared,parseId(replaceId,false));
        var generated=generatedFields(prepared);
        if(!generated.isEmpty()){
            try(var permit=admission.acquire(access.capture())){
                for(var field:generated)validateNativeFormula(field);
            }
            verify(input);
            formulaCommit.stage(target,generated);
        }
        for(var view:prepared.getCanvasViewInfo().values()) {
            if(!"VQuery".equals(view.getType()))authorization.requireReferenceOrganization(BusiResourceEnum.DATASET,view.getTableId(),
                    EnterpriseIdentityContext.requireVerifiedActor().organizationId());
            view.setSceneId(target);
        }
        requireEditorCanvas(target);
        conversations.requireReportEditorBinding(input.sessionId(),replaceId);
        if(replaceId!=null)checkEditorChart(targetId,replaceId);
        return new EditorPatch(prepared.getComponentData(),prepared.getCanvasViewInfo(),replaceId);
    }

    public record MetricAxis(String id,String summary){}
    public record MetricPatch(String chartId,String datasetId,String type,List<MetricAxis> dimensions,
                              List<MetricAxis> originalMetrics,List<ChartViewFieldDTO> additions){}
    /** Append-only native metric patch. The editor retains all existing axes and dependent relations. */
    public MetricPatch prepareMetricExtension(Create input,String targetId,String chartId) throws Exception{
        if(!"dashboard".equals(input.type()))throw AiErrors.error("invalid");
        Long target=parseId(targetId,false),chart=parseId(chartId,false);
        checkEditorChart(targetId,chartId);
        var result=verify(input);
        requireUnmatchedConfirmation(input,result.reportPlan());
        conversations.requireReportEditorBinding(input.sessionId(),chartId);
        var plan=result.reportPlan();
        if(plan.charts().size()!=1||plan.selectors()!=null&&!plan.selectors().isEmpty()||
                plan.linkages()!=null&&!plan.linkages().isEmpty())throw AiErrors.error("invalid");
        var spec=plan.charts().getFirst();
        if(spec.datasetId()!=null||spec.filters()!=null&&!spec.filters().isEmpty()||
                spec.drillFields()!=null&&!spec.drillFields().isEmpty()||
                spec.metrics().stream().anyMatch(m->m.comparison()!=null))throw AiErrors.error("invalid");
        var original=chartViews.getDetails(chart,"snapshot");
        if(original==null)original=chartViews.getDetails(chart,"core");
        if(original==null||!Objects.equals(original.getId(),chart)||!Objects.equals(original.getSceneId(),target)||
                !Objects.equals(original.getTableId(),parseId(result.resourceId(),false)))throw AiErrors.error("scope_changed");
        var prepared=prepare(input,false);
        retainChartIdentity(prepared,chart);
        var candidate=prepared.getCanvasViewInfo().get(chart);
        var patch=metricExtension(original,candidate);
        var generated=patch.additions().stream().filter(f->Objects.equals(f.getChartId(),chart)&&Objects.equals(f.getExtField(),2)).toList();
        if(!generated.isEmpty()){
            try(var permit=admission.acquire(access.capture())){
                for(var field:generated)validateNativeFormula(field);
            }
        }
        verify(input);
        checkEditorChart(targetId,chartId);
        conversations.requireReportEditorBinding(input.sessionId(),chartId);
        if(!generated.isEmpty())formulaCommit.stage(target,generated);
        return patch;
    }
    static MetricPatch metricExtension(ChartViewDTO original,ChartViewDTO candidate){
        if(original==null||candidate==null||original.getId()==null||original.getTableId()==null||
                !Objects.equals(original.getId(),candidate.getId())||!Objects.equals(original.getTableId(),candidate.getTableId())||
                !Set.of("bar","line").contains(Objects.toString(original.getType(),""))||
                !Objects.equals(original.getType(),candidate.getType())||!"antv".equals(original.getRender())||
                Boolean.TRUE.equals(original.getIsPlugin())||original.getXAxis()==null||original.getXAxis().size()!=1||
                candidate.getXAxis()==null||candidate.getXAxis().size()!=1||original.getYAxis()==null||
                original.getYAxis().isEmpty()||candidate.getYAxis()==null||candidate.getYAxis().size()>4||
                candidate.getYAxis().size()<=original.getYAxis().size())throw AiErrors.error("unsupported");
        if(java.util.stream.Stream.of(original.getXAxisExt(),original.getYAxisExt(),original.getExtStack(),
                original.getExtBubble(),original.getExtLabel(),original.getExtTooltip(),original.getExtColor())
                .anyMatch(a->a!=null&&!a.isEmpty()))throw AiErrors.error("unsupported");
        var dimensions=original.getXAxis().stream().map(AiReportDraftService::metricAxis).toList();
        if(!dimensions.equals(candidate.getXAxis().stream().map(AiReportDraftService::metricAxis).toList()))
            throw AiErrors.error("scope_changed");
        var prior=original.getYAxis().stream().map(AiReportDraftService::metricAxis).toList();
        var proposed=candidate.getYAxis().stream().map(AiReportDraftService::metricAxis).toList();
        if(!prior.equals(proposed.subList(0,prior.size())))throw AiErrors.error("scope_changed");
        var added=new ArrayList<>(candidate.getYAxis().subList(prior.size(),proposed.size()));
        var ids=new HashSet<String>();
        for(var axis:proposed)if(!ids.add(axis.id()))throw AiErrors.error("invalid");
        added.forEach(f->f.setSort("none"));
        return new MetricPatch(original.getId().toString(),original.getTableId().toString(),original.getType(),dimensions,prior,List.copyOf(added));
    }
    private static MetricAxis metricAxis(ChartViewFieldDTO f){
        if(f==null||f.getId()==null||Boolean.TRUE.equals(f.getDesensitized())||
                f.getCompareCalc()!=null&&f.getCompareCalc().getType()!=null&&!"none".equals(f.getCompareCalc().getType()))
            throw AiErrors.error("unsupported");
        return new MetricAxis(f.getId().toString(),Objects.toString(f.getSummary(),""));
    }

    /** A single validated independent replacement may retain its native chart identity.
     * Rewrite only the newly assembled chart and its own generated formula ownership,
     * never a shared dataset field or a client-supplied resource reference. */
    static void retainChartIdentity(DataVisualizationBaseRequest request,Long target){
        if(target==null||target<=0||request.getCanvasViewInfo().size()!=1)throw AiErrors.error("invalid");
        try{
            var entry=request.getCanvasViewInfo().entrySet().iterator().next();
            var old=entry.getKey();var view=entry.getValue();
            var nodes=JSON.readTree(request.getComponentData());
            if(!nodes.isArray()||nodes.size()!=1||!"UserView".equals(nodes.get(0).path("component").asText())||
                    !Objects.equals(old,view.getId())||!old.toString().equals(nodes.get(0).path("id").asText())||
                    "VQuery".equals(view.getType()))throw AiErrors.error("invalid");
            for(var f:view.getYAxis()){
                if(Objects.equals(f.getChartId(),old)&&Objects.equals(f.getExtField(),2)){
                    if(Objects.equals(f.getId(),target))throw AiErrors.error("invalid");
                    f.setChartId(target);
                }
            }
            view.setId(target);
            ((com.fasterxml.jackson.databind.node.ObjectNode)nodes.get(0)).put("id",target.toString());
            request.setCanvasViewInfo(new LinkedHashMap<>(Map.of(target,view)));
            request.setComponentData(JSON.writeValueAsString(nodes));
        }catch(java.io.IOException malformed){throw AiErrors.error("invalid");}
    }

    /** No write: used by authenticated preview and by the native editor. */
    public io.dataease.api.ai.conversation.AiConversationDtos.Result verify(Create input) {
        var owner=access.capture();
        runtime.verifyUsage(owner);
        var result=conversations.checkApplication(input.sessionId(),input.executionId(),
                new Application(input.contextVersion(),input.draftVersion()));
        if (!"REPORT_SUGGESTION".equals(result.type()) || result.reportPlan()==null) throw AiErrors.error("invalid");
        return result;
    }

    io.dataease.api.ai.conversation.AiConversationDtos.Result verifyRead(Create input) {
        if (!input.executionId().startsWith("preview-")) return verify(input);
        runtime.verifyUsage(access.capture());
        return conversations.checkRestoredPreview(input.sessionId(), input.executionId(),
                new Application(input.contextVersion(), input.draftVersion()));
    }

    /** Only names referenced by the owned validated plan. Includes fields discovered by a late search. */
    public Map<String,Map<String,String>> fieldLabels(Create input) {
        var result = verifyRead(input);
        var plan = result.reportPlan();
        var wanted = new LinkedHashMap<String,Set<String>>();
        var dataset = (java.util.function.IntFunction<String>) index ->
                Objects.requireNonNullElse(plan.charts().get(index).datasetId(),result.resourceId());
        for (int index=0; index<plan.charts().size(); index++) {
            var chart = plan.charts().get(index);
            var ids = wanted.computeIfAbsent(dataset.apply(index), ignored -> new LinkedHashSet<>());
            ids.addAll(chart.dimensions());
            if (chart.drillFields()!=null) ids.addAll(chart.drillFields());
            if (chart.filters()!=null) chart.filters().forEach(filter -> ids.add(filter.fieldId()));
            for (var metric : chart.metrics()) {
                if (metric.fieldId()!=null) ids.add(metric.fieldId());
                if (metric.comparison()!=null && metric.comparison().dateFieldId()!=null)
                    ids.add(metric.comparison().dateFieldId());
                if (metric.calculation()!=null) {
                    var expression = io.dataease.engine.utils.VerifiedFieldExpression.parse(metric.calculation().expression())
                            .orElseThrow(() -> AiErrors.error("invalid"));
                    expression.fieldIds().forEach(id -> ids.add(id.toString()));
                }
            }
        }
        if (plan.selectors()!=null) for (var selector : plan.selectors()) {
            wanted.get(dataset.apply(Objects.requireNonNullElse(selector.sourceChart(),0))).add(selector.fieldId());
            if (selector.bindings()!=null) for (var binding : selector.bindings())
                wanted.get(dataset.apply(binding.chart())).add(binding.fieldId());
        }
        if (plan.linkages()!=null) for (var link : plan.linkages()) {
            wanted.get(dataset.apply(link.sourceChart())).add(link.fieldId());
            if (link.targetFieldId()!=null) wanted.get(dataset.apply(link.targetChart())).add(link.targetFieldId());
        }
        var labels = new LinkedHashMap<String,Map<String,String>>();
        wanted.forEach((key, ids) -> {
            Long id = parseId(key,false);
            guard.dataset(id,AuthEnum.READ);
            guard.dataset(id,AuthEnum.USER);
            var allowed = AiReportFields.allowed(id,fields.listFieldsWithPermissions(id));
            var names = new LinkedHashMap<String,String>();
            for (String fieldId : ids) {
                var field = allowed.get(fieldId);
                if (field==null) throw AiErrors.error("scope_changed");
                names.put(fieldId,AiReportFields.describe(field,"").name());
            }
            labels.put(key,Map.copyOf(names));
        });
        verifyRead(input);
        return Map.copyOf(labels);
    }

    public DataVisualizationBaseRequest prepare(Create input, boolean checkDestination) {
        var result=checkDestination ? verify(input) : verifyRead(input);
        Long dataset=parseId(result.resourceId(),false);
        Long pid=parseId(input.pid(),true);
        var fresh=new LinkedHashMap<Long,List<DatasetTableFieldDTO>>();
        for(Long selected:planDatasets(dataset,result.reportPlan())){
            guard.dataset(selected,AuthEnum.READ);
            guard.dataset(selected,AuthEnum.USER);
            authorization.requireReferenceOrganization(BusiResourceEnum.DATASET,selected,
                    EnterpriseIdentityContext.requireVerifiedActor().organizationId());
            fresh.put(selected,fields.listFieldsWithPermissions(selected));
        }
        if (checkDestination) destinations.check(pid,"dataV".equals(input.type())?BusiResourceEnum.SCREEN:BusiResourceEnum.PANEL);
        AiReportNativeComponents.requireAppearance(result.reportPlan(),input.appearances());
        var request=assembleScoped(input,result.reportPlan(),dataset,pid,fresh,IDUtils::snowID,checkDestination);
        // A restored preview has no executable run. Repeat the same check after binding fields
        // without giving its read-only marker the authority to create or edit a canvas.
        if (checkDestination) verify(input);
        else verifyRead(input);
        return request;
    }

    static Long parseId(String value,boolean root) {
        try {
            if (value==null || !value.matches(root?"0|[1-9][0-9]{0,18}":"[1-9][0-9]{0,18}")) throw new IllegalArgumentException();
            return Long.parseLong(value);
        } catch (RuntimeException malformed) { throw AiErrors.error("invalid"); }
    }

    static DataVisualizationBaseRequest assemble(Create input,AiReportPlan plan,Long dataset,Long pid,
                                                   List<DatasetTableFieldDTO> fresh,Supplier<Long> ids) {
        return assembleScoped(input,plan,dataset,pid,Map.of(dataset,fresh),ids);
    }
    static List<Long> planDatasets(Long primary,AiReportPlan plan){
        var ids=new LinkedHashSet<Long>();ids.add(primary);
        if(plan==null||plan.charts()==null||plan.charts().size()>24)throw AiErrors.error("invalid");
        for(var chart:plan.charts()){
            if(chart==null)throw AiErrors.error("invalid");
            if(chart.datasetId()!=null)ids.add(parseId(chart.datasetId(),false));
        }
        if(ids.size()>4)throw AiErrors.error("invalid");
        return List.copyOf(ids);
    }
    static DataVisualizationBaseRequest assembleScoped(Create input,AiReportPlan plan,Long primary,Long pid,
            Map<Long,List<DatasetTableFieldDTO>> fresh,Supplier<Long> ids){
        return assembleScoped(input,plan,primary,pid,fresh,ids,true);
    }

    private static DataVisualizationBaseRequest assembleScoped(Create input,AiReportPlan plan,Long primary,Long pid,
            Map<Long,List<DatasetTableFieldDTO>> fresh,Supplier<Long> ids,boolean newCanvas){
        var canonicalScopes=new LinkedHashMap<String,Map<String,DatasetTableFieldDTO>>();
        var projections=new LinkedHashMap<String,Map<String,AiReportValidator.Field>>();
        fresh.forEach((dataset,fields)->{
            var canonical=AiReportFields.allowed(dataset,fields);
            var projection=new LinkedHashMap<String,AiReportValidator.Field>();
            canonical.forEach((id,f)->projection.put(id,AiReportFields.describe(f,"")));
            canonicalScopes.put(dataset.toString(),canonical);
            projections.put(dataset.toString(),projection);
        });
        plan=AiReportValidator.validateScoped(plan,primary.toString(),projections);
        if (input.appearances()==null || input.appearances().size()!=plan.charts().size())
            throw new IllegalArgumentException("invalid appearance count");
        try {
            JsonNode canvas=JSON.readTree(input.canvasStyleData());
            if (canvas==null || !canvas.isObject() || !Set.of("dashboard","dataV").contains(input.type()) || !input.type().equals(canvas.path("dvType").asText()))
                throw new IllegalArgumentException("invalid canvas style");
            // Validate bounded JSON before copying native UI appearance defaults.
            if (JSON.writeValueAsString(input.appearances()).length()>1200000)
                throw new IllegalArgumentException("appearance too large");
            var components=new ArrayList<Map<String,Object>>();
            var views=new LinkedHashMap<Long,ChartViewDTO>();
            boolean screen="dataV".equals(input.type());
            int columns=plan.columns()==null?2:plan.columns();
            int width=72/columns;
            boolean selectors=plan.selectors()!=null&&!plan.selectors().isEmpty();
            var design=plan.design();
            var skin=design==null?null:design.skin();
            boolean heading=newCanvas && skin!=null && skin.heading();
            int header=(selectors?6:0)+(heading?3:0);
            if(skin!=null){
                var canvasStyle=(com.fasterxml.jackson.databind.node.ObjectNode)canvas;
                canvasStyle.put("backgroundColorSelect",true);
                canvasStyle.put("backgroundImageEnable",false);
                canvasStyle.put("background","");
                canvasStyle.put("backgroundColor",skin.background());
                canvasStyle.put("fontFamily",skin.font());
            }
            boolean dark=design==null?screen:"dark".equals(design.theme());
            if(screen){
                // v3 native actual-pixel coordinates; never let client scale create off-canvas geometry.
                var screenStyle=(com.fasterxml.jackson.databind.node.ObjectNode)canvas;
                screenStyle.put("width",1920);screenStyle.put("height",1080);
                screenStyle.put("scale",100);screenStyle.put("scaleWidth",100);screenStyle.put("scaleHeight",100);
                screenStyle.put("dataVActualSizeVersion",1);
                screenStyle.put("tScale",1);screenStyle.put("tScaleWidth",1);screenStyle.put("tScaleHeight",1);
            }
            var allocated=new HashSet<Long>();
            for (int i=0;i<plan.charts().size();i++) {
                var spec=plan.charts().get(i);
                Long dataset=spec.datasetId()==null?primary:parseId(spec.datasetId(),false);
                var canonical=canonicalScopes.get(dataset.toString());
                var style=input.appearances().get(i);
                if (style==null || style.customAttr()==null || style.customStyle()==null || style.senior()==null)
                    throw new IllegalArgumentException("invalid appearance");
                Long id=ids.get();
                if (id==null || id<=0 || !allocated.add(id)) throw new IllegalStateException("chart id unavailable");
                String nativeType=AiReportNativeComponents.type(plan,i);
                String render=AiReportNativeComponents.render(nativeType);
                var view=new ChartViewDTO();
                view.setId(id);
                view.setTableId(dataset);
                view.setType(nativeType);
                view.setTitle(spec.title());
                view.setRender(render);
                view.setDataFrom("dataset");
                view.setChartType("private");
                view.setIsPlugin(false);
                view.setResultMode("custom");
                view.setResultCount(1000);
                view.setRefreshViewEnable(false);
                view.setRefreshTime(5);
                view.setRefreshUnit("minute");
                view.setLinkageActive(true);
                view.setJumpActive(false);
                view.setStylePriority("view");
                view.setXAxis(spec.dimensions().stream().map(field->axis(canonical.get(field),"none","d")).toList());
                var metrics=new ArrayList<ChartViewFieldDTO>();
                for(var metric:spec.metrics()){
                    if(metric.calculation()==null){
                        var axis=axis(canonical.get(metric.fieldId()),metric.aggregation(),"q");
                        if(metric.comparison()!=null){
                            var compare=new ChartFieldCompareDTO();
                            if("indicator".equals(spec.type())){
                                compare.setField(Long.valueOf(metric.comparison().dateFieldId()));
                                var custom=new ChartFieldCompareCustomDTO();
                                custom.setTimeType(dateStyle(spec.dateGranularity()));
                                compare.setCustom(custom);
                                axis.setSort("none");
                            }else compare.setField(Long.valueOf(spec.dimensions().getFirst()));
                            compare.setType(metric.comparison().type());
                            compare.setResultData(metric.comparison().result());
                            axis.setCompareCalc(compare);
                            if("percent".equals(compare.getResultData()))
                                axis.getFormatterCfg().setType("percent").setDecimalCount(2);
                        }
                        metrics.add(axis);
                    }
                    else{
                        Long fieldId=ids.get();
                        if(fieldId==null||fieldId<=0||!allocated.add(fieldId)||canonical.containsKey(fieldId.toString()))
                            throw new IllegalStateException("field id unavailable");
                        metrics.add(calculatedAxis(metric.calculation(),fieldId,id,dataset));
                    }
                }
                if(metrics.size()>1)metrics.forEach(m->m.setSort("none"));
                view.setYAxis(metrics);
                if(spec.dateGranularity()!=null&&!view.getXAxis().isEmpty())
                    view.getXAxis().getFirst().setDateStyle(dateStyle(spec.dateGranularity()));
                if(spec.sort()!=null) {
                    boolean metric=spec.sort().startsWith("metric-");
                    view.getXAxis().forEach(f->f.setSort("none"));
                    view.getYAxis().forEach(f->f.setSort("none"));
                    (metric?view.getYAxis():view.getXAxis()).getFirst().setSort(spec.sort().endsWith("-desc")?"desc":"asc");
                }
                view.setXAxisExt(List.of());
                view.setYAxisExt(List.of());
                view.setExtStack(List.of());
                view.setExtBubble(List.of());
                view.setExtLabel(List.of());
                view.setExtTooltip(List.of());
                view.setExtColor(List.of());
                var drill=new ArrayList<ChartViewFieldDTO>();
                if(spec.drillFields()!=null&&!spec.drillFields().isEmpty()){
                    // Native drill list starts with the currently plotted dimension.
                    var first=axis(canonical.get(spec.dimensions().getFirst()),"none","d");
                    first.setDateStyle(view.getXAxis().getFirst().getDateStyle());
                    first.setDatePattern(view.getXAxis().getFirst().getDatePattern());
                    drill.add(first);
                    spec.drillFields().forEach(field->drill.add(axis(canonical.get(field),"none","d")));
                }
                view.setDrillFields(drill);
                view.setViewFields(List.of());
                view.setSortPriority(List.of());
                view.setFlowMapStartName(List.of());
                view.setFlowMapEndName(List.of());
                var filterTree=new FilterTreeObj();
                filterTree.setLogic("and");
                if(spec.filters()!=null) filterTree.setItems(spec.filters().stream().map(filter->{
                    var item=new FilterTreeItem();
                    item.setType("item");
                    item.setFieldId(Long.valueOf(filter.fieldId()));
                    item.setField(canonical.get(filter.fieldId()));
                    item.setFilterType("logic");
                    item.setTerm(filter.operator());
                    item.setValue(filter.value());
                    if(Objects.equals(canonical.get(filter.fieldId()).getDeType(),1)) item.setFilterTypeTime("dateValue");
                    return item;
                }).toList());
                view.setCustomFilter(filterTree);
                view.setCustomAttr(style.customAttr());
                view.setCustomStyle(AiReportDecorations.chartStyle(style.customStyle(),skin));
                view.setSenior(style.senior());
                views.put(id,view);

                var component=new LinkedHashMap<String,Object>();
                component.put("id",id.toString());
                component.put("component","UserView");
                component.put("innerType",nativeType);
                component.put("render",render);
                component.put("name",spec.title());
                component.put("label",spec.title());
                component.put("icon",nativeType);
                component.put("x",1+i%columns*width);
                component.put("y",1+header+i/columns*14);
                component.put("sizeX",width);
                component.put("sizeY",14);
                component.put("canvasId","canvas-main");
                component.put("isShow",true);
                component.put("isLock",false);
                component.put("isPlugin",false);
                component.put("editing",false);
                component.put("canvasActive",false);
                component.put("category","base");
                component.put("animations",List.of());
                component.put("groupStyle",Map.of());
                component.put("matrixStyle",Map.of());
                component.put("commonBackground",background());
                component.put("actionSelection",Map.of("linkageActive","custom"));
                component.put("style",Map.of("adaptation","adaptation","width",1200/columns,"height",300,
                        "left",i%columns*(1200/columns),"top",header*22+i/columns*300,"rotate",0,"opacity",1));
                if(design!=null) {
                    var position=design.positions().get(i);
                    component.put("x",1+position.x());
                    component.put("y",1+header+position.y());
                    component.put("sizeX",position.width());
                    component.put("sizeY",position.height());
                    component.put("style",AiReportLayout.designedRect(position,false,header));
                }
                component.put("propValue",Map.of("textValue","","urlList",List.of()));
                if(screen){
                    var rect=design==null?AiReportLayout.screenRect(i,plan.charts().size(),columns,selectors?144:0):
                            AiReportLayout.designedRect(design.positions().get(i),true,(selectors?144:0)+(heading?72:0));
                    component.put("style",rect);
                }
                if(dark){
                    var panel=background();
                    panel.put("backgroundColor","rgba(17,29,48,1)");
                    component.put("commonBackground",panel);
                }
                if(skin!=null)AiReportDecorations.panel(component,design,i,screen);
                components.add(component);
            }
            if(selectors) {
                Long queryId=ids.get();
                if(queryId==null||queryId<=0||!allocated.add(queryId))throw new IllegalStateException("query id unavailable");
                var query=AiReportQueryComponent.buildScoped(queryId,primary,plan.selectors(),canonicalScopes,views,plan.selectorButtons());
                if(screen){
                    query.component().put("style",AiReportLayout.screenSelectorRect());
                }
                if(heading){
                    query.component().put("y",4);
                    var rect=new LinkedHashMap<String,Object>(screen?AiReportLayout.screenSelectorRect():
                            Map.of("adaptation","adaptation","width",1200,"height",132,"left",0,"rotate",0,"opacity",1));
                    rect.put("top",screen?88:66);
                    query.component().put("style",rect);
                }
                if(dark){
                    var panel=background();
                    panel.put("backgroundColor","rgba(17,29,48,1)");
                    query.component().put("commonBackground",panel);
                    var queryStyle=new LinkedHashMap<String,Object>(query.view().getCustomStyle());
                    if(queryStyle.get("component") instanceof Map<?,?> original){
                        var componentStyle=new LinkedHashMap<String,Object>();
                        original.forEach((key,value)->componentStyle.put(String.valueOf(key),value));
                        componentStyle.put("labelColor","#ffffff");
                        queryStyle.put("component",componentStyle);
                        query.view().setCustomStyle(queryStyle);
                    }
                }
                if(skin!=null)AiReportDecorations.panel(query.component(),design,-1,screen);
                components.addFirst(query.component());
                views.put(queryId,query.view());
            }
            AiReportNativeComponents.requireInventory(plan,components,views);
            if(newCanvas && skin!=null)AiReportDecorations.wrap(plan,components,screen,allocated,ids);
            if(!screen)AiReportLayout.mobile(components,views);
            var request=new DataVisualizationBaseRequest();
            request.setName(plan.name());
            request.setPid(pid);
            request.setType(input.type());
            request.setNodeType("leaf");
            request.setCanvasStyleData(JSON.writeValueAsString(canvas));
            request.setComponentData(JSON.writeValueAsString(components));
            request.setCanvasViewInfo(views);
            request.setContentId(UUID.randomUUID().toString().replace("-",""));
            request.setCheckHistory(true);
            request.setMobileLayout(!screen);
            return request;
        } catch (java.io.IOException malformed) {
            throw new IllegalArgumentException("invalid appearance");
        }
    }
    static ChartViewFieldDTO calculatedAxis(AiReportPlan.Calculation formula,Long id,Long chart,Long dataset){
        var field=new DatasetTableFieldDTO();
        field.setId(id);field.setChartId(chart);field.setDatasetGroupId(dataset);
        field.setName(formula.name());field.setOriginName(formula.expression());
        String alias=io.dataease.dataset.utils.TableUtils.fieldNameShort(id.toString());
        field.setDataeaseName(alias);field.setFieldShortName(alias);
        field.setType("DECIMAL");field.setDeType(3);field.setDeExtractType(3);field.setGroupType("q");
        field.setExtField(2);field.setChecked(true);field.setParams(List.of());
        var metric=axis(field,"","q");
        metric.setAgg(true);
        return metric;
    }
    private static String dateStyle(String grain){
        return switch(grain){case "year" -> "y";case "month" -> "y_M";default -> "y_M_d";};
    }
    private static ChartViewFieldDTO axis(DatasetTableFieldDTO field,String summary,String group) {
        var result=new ChartViewFieldDTO();
        BeanUtils.copyProperties(field,result);
        result.setSummary(summary);
        result.setGroupType(group);
        result.setSort("asc");
        result.setDateStyle("y_M_d");
        result.setDatePattern("date_sub");
        result.setFilter(new ArrayList<>());
        if ("q".equals(group)) {
            result.setCompareCalc(new ChartFieldCompareDTO());
            result.setFormatterCfg(new FormatterCfgDTO().setDecimalCount(2).setThousandSeparator(true));
        }
        return result;
    }
    static Map<String,Object> background() {
        var background=new LinkedHashMap<String,Object>();
        background.put("backgroundColorSelect",true);
        background.put("backgroundColor","rgba(255,255,255,1)");
        background.put("backdropFilterEnable",false);
        background.put("backdropFilter",4);
        background.put("backgroundImageEnable",false);
        background.put("backgroundType","innerImage");
        background.put("innerImage","board/board_1.svg");
        background.put("innerImageColor","rgba(16,148,229,1)");
        background.put("outerImage",null);
        background.put("innerPadding",Map.of("mode","uniform","top",12));
        background.put("borderRadius",Map.of("mode","uniform","topLeft",0));
        return background;
    }
}
