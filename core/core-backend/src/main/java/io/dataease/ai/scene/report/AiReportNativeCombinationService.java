package io.dataease.ai.scene.report;

import io.dataease.ai.engine.runtime.AiRuntimeManage;
import io.dataease.ai.scene.report.AiReportDraftService.Appearance;
import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.support.AiErrors;
import io.dataease.api.ai.conversation.AiReportPlan;
import io.dataease.dataset.manage.DatasetTableFieldManage;
import io.dataease.enterprise.security.JdbcQueryCancellation;
import io.dataease.enterprise.security.QueryPolicyGuard;
import io.dataease.utils.IDUtils;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;

import java.util.*;

/** Rebind an explicitly mapped combination to a single authorized native dataset. The source
 * aggregates are never persisted, joined in memory or substituted for a database preview. */
@Service
public class AiReportNativeCombinationService {
    public record Mapping(@NotBlank String datasetId,
                          @NotNull @Size(min=2,max=4) List<@NotBlank String> fieldIds,
                          String groupField, String dateField, boolean confirmed) {}
    public record Request(@NotBlank String canvasId, @NotBlank @Size(max=80) String title,
                          @NotNull AiReportCombinationCanvasService.Definition source,
                          @Valid @NotNull Mapping mapping,
                          @NotBlank @Pattern(regexp="indicator|bar|line") String chartType,
                          boolean breakdown, boolean selector,
                          @NotNull @Size(min=1,max=2) List<@Valid @NotNull Appearance> appearances) {}
    public record Result(String expression, AiReportPreviewService.Preview preview, AiReportDraftService.EditorPatch patch) {}

    private final AiReportCompareService comparisons;
    private final AiReportDraftService drafts;
    private final AiReportPreviewService previews;
    private final AiReportFormulaCommitService formulas;
    private final AiReportCreateScene reports;
    private final AiAccess access;
    private final AiRuntimeManage runtime;
    private final AiReportQueryAdmission admission;
    private final QueryPolicyGuard policy;
    private final DatasetTableFieldManage fields;

    public AiReportNativeCombinationService(AiReportCompareService comparisons, AiReportDraftService drafts,
            AiReportPreviewService previews, AiReportFormulaCommitService formulas, AiReportCreateScene reports,
            AiAccess access, AiRuntimeManage runtime, AiReportQueryAdmission admission, QueryPolicyGuard policy,
            DatasetTableFieldManage fields) {
        this.comparisons=comparisons;
        this.drafts=drafts;
        this.previews=previews;
        this.formulas=formulas;
        this.reports=reports;
        this.access=access;
        this.runtime=runtime;
        this.admission=admission;
        this.policy=policy;
        this.fields=fields;
    }

    static AiReportCompareService.CombinationRequest original(Request request) {
        var source=request.source();
        if (source==null) throw AiErrors.error("invalid");
        return new AiReportCompareService.CombinationRequest(source.operands(), source.grouped(), source.comparable(),
                source.formula(), AiReportCompareService.queryAppearance());
    }

    /** Build the plan solely from field IDs, typed operations and the bounded combination AST.
     * Distinct date windows cannot truthfully be represented by one shared native chart filter. */
    static AiReportPlan plan(Request request) {
        var source=original(request);
        var formula=AiReportCompareService.validateShape(source);
        var mapping=request.mapping();
        if (mapping==null || !mapping.confirmed() || mapping.fieldIds()==null
                || mapping.fieldIds().size()!=source.operands().size()
                || source.grouped()!=(mapping.groupField()!=null)
                || (source.grouped() ? !Set.of("bar","line").contains(request.chartType())
                                     : !"indicator".equals(request.chartType()) || request.breakdown() || request.selector()))
            throw AiErrors.error("invalid");
        AiReportDraftService.parseId(mapping.datasetId(),false);
        if (source.grouped()) AiReportDraftService.parseId(mapping.groupField(),false);
        var first=source.operands().getFirst().operand();
        if ((first.dateField()==null)!=(mapping.dateField()==null)) throw AiErrors.error("invalid");
        var metrics=new ArrayList<AiReportPlan.Metric>();
        var symbols=new ArrayList<String>();
        for (int i=0; i<source.operands().size(); i++) {
            var operand=source.operands().get(i).operand();
            if (!Objects.equals(first.from(),operand.from()) || !Objects.equals(first.until(),operand.until()))
                throw AiErrors.error("unsupported");
            var id=mapping.fieldIds().get(i);
            AiReportDraftService.parseId(id,false);
            if (id.equals(mapping.groupField())) throw AiErrors.error("invalid");
            var symbol=operand.aggregation().toUpperCase(Locale.ROOT)+"(["+id+"])";
            if (symbols.contains(symbol) || request.breakdown() && metrics.stream().anyMatch(m -> m.fieldId().equals(id)))
                throw AiErrors.error("invalid");
            symbols.add(symbol);
            metrics.add(new AiReportPlan.Metric(id,operand.aggregation()));
        }
        var dates=AiReportCompareService.dateFilters(new AiReportCompareService.Operand(mapping.datasetId(),
                mapping.fieldIds().getFirst(),first.aggregation(),mapping.dateField(),first.from(),first.until()));
        var calculation=new AiReportPlan.Calculation(request.title(),formula.nativeExpression(symbols));
        var dims=source.grouped() ? List.of(mapping.groupField()) : List.<String>of();
        var charts=new ArrayList<AiReportPlan.Chart>();
        charts.add(new AiReportPlan.Chart(request.chartType(),request.title(),dims,
                List.of(new AiReportPlan.Metric(null,"formula",calculation)),null,null,dates));
        if (request.breakdown()) charts.add(new AiReportPlan.Chart("table-normal","指标构成",dims,metrics,null,null,dates));
        var selectors=request.selector() ? List.of(new AiReportPlan.Selector(mapping.groupField(),"select")) : null;
        return new AiReportPlan("组合指标",List.copyOf(charts),charts.size(),selectors,null,null,
                request.selector() ? List.of("sure","reset","clear") : null);
    }

    /** Prepare an unsaved patch only. A separate user action applies it in the native editor.
     * SQL execution mutates axis encodings, so never reuse those objects for the editable patch. */
    public Result prepare(Request input, boolean stage) throws Exception {
        var owner=access.capture();
        String usage=runtime.usageRevision(owner);
        var snapshot=policy.capture();
        if (snapshot.link()!=null) throw AiErrors.error("forbidden");
        drafts.checkEditorLayout(input.canvasId());
        var plan=plan(input);
        var datasets=new LinkedHashSet<Long>();
        var dataset=AiReportDraftService.parseId(input.mapping().datasetId(),false);
        datasets.add(dataset);
        for (var item:input.source().operands())
            datasets.add(AiReportDraftService.parseId(item.operand().datasetId(),false));
        reports.requireDataset(dataset);
        comparisons.validateCombination(original(input));
        AiReportNativeComponents.requireAppearance(plan,input.appearances());
        var create=new AiReportDraftService.Create("combination","combination","combination","combination",
                "0","{\"dvType\":\"dashboard\"}",input.appearances());
        var canvas=AiReportDraftService.parseId(input.canvasId(),false);
        try (var permit=admission.acquire(owner)) {
            var fresh=fields.listFieldsWithPermissions(dataset);
            var allowed=AiReportFields.allowed(dataset,fresh);
            verifyMappings(input,allowed);
            var prepared=AiReportDraftService.assemble(create,plan,dataset,0L,fresh,IDUtils::snowID);
            var view=prepared.getCanvasViewInfo().values().iterator().next();
            var generated=AiReportDraftService.generatedFields(prepared);
            if (generated.size()!=1 || !view.getId().equals(generated.getFirst().getChartId()))
                throw AiErrors.error("invalid");
            var expression=generated.getFirst().getOriginName();
            policy.requireCurrentScoped(snapshot,datasets);
            drafts.validateNativeFormula(generated.getFirst());
            policy.requireCurrentScoped(snapshot,datasets);
            view.setSenior(Map.of());
            var preview=previews.query(AiReportPreviewFields.bind(view,generated));
            policy.requireCurrentScoped(snapshot,datasets);
            if (preview.rows().isEmpty() || preview.rows().stream().allMatch(row -> row.getLast()==null))
                throw AiErrors.error("response_invalid");
            if (!stage) {
                // Looking at a formula must not reserve a two-hour edit ticket. Applying it
                // performs a new permission check and native query before staging any metadata.
                drafts.checkEditorLayout(input.canvasId());
                comparisons.validateCombination(original(input));
                reports.requireDataset(dataset);
                if (!owner.equals(access.capture()) || !Objects.equals(usage, runtime.usageRevision(owner)))
                    throw AiErrors.error("scope_changed");
                policy.requireCurrentScoped(snapshot, datasets);
                JdbcQueryCancellation.requireNotCancelled();
                return new Result(expression, preview, null);
            }
            var refreshed=fields.listFieldsWithPermissions(dataset);
            verifyMappings(input,AiReportFields.allowed(dataset,refreshed));
            var patch=AiReportDraftService.assemble(create,plan,dataset,0L,refreshed,IDUtils::snowID);
            var staged=AiReportDraftService.generatedFields(patch);
            if (staged.size()!=1 || !expression.equals(staged.getFirst().getOriginName()))
                throw AiErrors.error("scope_changed");
            drafts.validateNativeFormula(staged.getFirst());
            drafts.checkEditorLayout(input.canvasId());
            comparisons.validateCombination(original(input));
            reports.requireDataset(dataset);
            if (!owner.equals(access.capture()) || !Objects.equals(usage,runtime.usageRevision(owner)))
                throw AiErrors.error("scope_changed");
            policy.requireCurrentScoped(snapshot,datasets);
            JdbcQueryCancellation.requireNotCancelled();
            patch.getCanvasViewInfo().values().forEach(chart -> chart.setSceneId(canvas));
            formulas.stage(canvas,staged);
            return new Result(expression,preview,new AiReportDraftService.EditorPatch(
                    patch.getComponentData(),patch.getCanvasViewInfo(),null));
        }
    }

    private void verifyMappings(Request input, Map<String,io.dataease.extensions.datasource.dto.DatasetTableFieldDTO> target) {
        var mapping=input.mapping();
        var sources=new HashMap<String,Map<String,io.dataease.extensions.datasource.dto.DatasetTableFieldDTO>>();
        for (int i=0; i<input.source().operands().size(); i++) {
            var item=input.source().operands().get(i);
            var operand=item.operand();
            var fieldsById=sources.computeIfAbsent(operand.datasetId(),id -> {
                var source=AiReportDraftService.parseId(id,false);
                return AiReportFields.allowed(source,fields.listFieldsWithPermissions(source));
            });
            var from=fieldsById.get(operand.fieldId());
            var to=target.get(mapping.fieldIds().get(i));
            if (from==null || to==null || !Objects.equals(to.getExtField(),0)
                    || !compatible(from.getDeType(),to.getDeType())) throw AiErrors.error("invalid");
            if (input.source().grouped()) {
                var key=fieldsById.get(item.key());
                var mapped=target.get(mapping.groupField());
                if (key==null || mapped==null || !Objects.equals(mapped.getExtField(),0)
                        || !Objects.equals(key.getDeType(),mapped.getDeType())) throw AiErrors.error("invalid");
            }
        }
        if (mapping.dateField()!=null) {
            var date=target.get(mapping.dateField());
            if (date==null || !Objects.equals(date.getExtField(),0) || !Objects.equals(date.getDeType(),1))
                throw AiErrors.error("invalid");
        }
    }

    private static boolean compatible(Integer a,Integer b) {
        return a!=null && b!=null && (a.equals(b) || Set.of(2,3).contains(a) && Set.of(2,3).contains(b));
    }
}
