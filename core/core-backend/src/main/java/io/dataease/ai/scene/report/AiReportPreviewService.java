package io.dataease.ai.scene.report;

import io.dataease.ai.support.AiErrors;
import io.dataease.ai.security.identity.AiAccess;
import io.dataease.api.chart.ChartDataApi;
import io.dataease.enterprise.security.QueryPolicyGuard;
import io.dataease.enterprise.security.JdbcQueryCancellation;
import io.dataease.extensions.view.dto.ChartExtRequest;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.extensions.view.dto.ChartViewFieldDTO;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
import org.springframework.stereotype.Service;
import java.util.*;

/** Read-only, foreground query. No servlet context or database credentials are passed to model workers. */
@Service
public class AiReportPreviewService {
    static final int LIMIT=50;
    public record Request(@Valid @NotNull AiReportDraftService.Create proposal, @Min(0) @Max(23) int chartIndex) {}
    public record Column(String id,String name,String aggregation,boolean metric) {}
    public record Preview(String title,String type,List<Column> columns,List<List<String>> rows,boolean limitReached) {
        @com.fasterxml.jackson.annotation.JsonProperty("outlierChecks")
        public List<AiReportNumbers.OutlierCheck> outlierChecks() { return AiReportNumbers.outliers(this); }
        @com.fasterxml.jackson.annotation.JsonProperty("facts")
        public AiReportNumbers.Facts facts(){return AiReportNumbers.facts(this);}
    }
    private final AiReportDraftService drafts;
    private final ChartDataApi charts;
    private final QueryPolicyGuard policy;
    private final AiAccess access;
    private final AiReportQueryAdmission admission;

    public AiReportPreviewService(AiReportDraftService drafts,ChartDataApi charts,QueryPolicyGuard policy,AiAccess access,AiReportQueryAdmission admission) {
        this.drafts=drafts;this.charts=charts;this.policy=policy;this.access=access;this.admission=admission;
    }

    public Preview preview(Request request) throws Exception {
        try(var permit=admission.acquire(access.capture())){
            var snapshot=policy.capture();
            var prepared=drafts.prepare(request.proposal(),false);
            var views=prepared.getCanvasViewInfo().values().stream().filter(v->!"VQuery".equals(v.getType())).toList();
            if(request.chartIndex()<0||request.chartIndex()>=views.size())throw AiErrors.error("invalid");
            var view=views.get(request.chartIndex());
            Long chartId=view.getId();
            var generated=AiReportDraftService.generatedFields(prepared).stream()
                    .filter(f->Objects.equals(f.getChartId(),chartId)).toList();
            if(!generated.isEmpty()){
                if(snapshot.link()!=null)throw AiErrors.error("forbidden");
                for(var field:generated)drafts.validateNativeFormula(field);
                drafts.verifyRead(request.proposal());
                policy.requireCurrent(snapshot,view.getTableId());
                view=AiReportPreviewFields.bind(view,generated);
            }
            var projected=query(view);
            policy.requireCurrent(snapshot,view.getTableId());
            drafts.verifyRead(request.proposal());
            policy.requireCurrent(snapshot,view.getTableId());
            JdbcQueryCancellation.requireNotCancelled();
            return projected;
        }
    }
    Preview query(ChartViewDTO view) throws Exception {
        // One bounded result query after any formula checks; no export flag or client-supplied SQL.
        view.setResultCount(LIMIT);
        view.setResultMode("custom");
        var ext=new ChartExtRequest();
        ext.setResultCount(LIMIT);
        ext.setResultMode("custom");
        ext.setGoPage(1L);
        ext.setPageSize((long)LIMIT);
        ext.setCache(false);
        view.setChartExtRequest(ext);
        var expected=new ArrayList<ChartViewFieldDTO>();
        expected.addAll(view.getXAxis());
        expected.addAll(view.getYAxis());
        // Native chart API expects Base64 expression transport even for saved calculated fields.
        io.dataease.dataset.utils.DatasetUtils.viewEncode(view);
        JdbcQueryCancellation.requireNotCancelled();
        var result=charts.getData(view);
        JdbcQueryCancellation.requireNotCancelled();
        if("indicator".equals(view.getType())&&expected.size()==1){
            var comparison=expected.getFirst().getCompareCalc();
            if(comparison!=null&&comparison.getField()!=null&&comparison.getType()!=null&&!"none".equals(comparison.getType())){
                if(result==null||result.getData()==null||
                        !(result.getData().get("fields") instanceof List<?> metadata)||metadata.size()!=2||
                        !(metadata.getFirst() instanceof ChartViewFieldDTO date)||
                        !Objects.equals(date.getId(),comparison.getField())||!Objects.equals(date.getDeType(),1)||
                        !Objects.equals(date.getDatasetGroupId(),view.getTableId())||Boolean.TRUE.equals(date.getDesensitized()))
                    throw AiErrors.error("scope_changed");
                expected.addFirst(date);
                var preview=project(view.getTitle(),view.getType(),expected,result);
                if(preview.rows().size()>1)throw AiErrors.error("response_invalid");
                return preview;
            }
        }
        return project(view.getTitle(),view.getType(),expected,result);
    }

    static Preview project(String title,String type,List<ChartViewFieldDTO> expected,ChartViewDTO result) {
        if (result==null || result.getData()==null ||
                !(result.getData().get("fields") instanceof List<?> metadata) ||
                !(result.getData().get("tableRow") instanceof List<?> rows) ||
                expected.isEmpty() || metadata.size()!=expected.size() || rows.size()>LIMIT)
            throw AiErrors.error("response_invalid");
        var columns=new ArrayList<Column>();
        var keys=new ArrayList<String>();
        for(int i=0;i<expected.size();i++) {
            var f=expected.get(i);
            if (!(metadata.get(i) instanceof ChartViewFieldDTO actual)
                    || !Objects.equals(f.getId(),actual.getId()) || Boolean.TRUE.equals(actual.getDesensitized())
                    || actual.getDataeaseName()==null || keys.contains(actual.getDataeaseName()))
                throw AiErrors.error("scope_changed");
            keys.add(actual.getDataeaseName());
            String aggregation=Objects.toString(f.getSummary(),"");
            var comparison=f.getCompareCalc();
            if(comparison!=null&&!"none".equals(comparison.getType())&&comparison.getType()!=null)
                aggregation+=" / "+comparison.getType()+" / "+comparison.getResultData()
                        +("percent".equals(comparison.getResultData())?" (fraction)":"");
            columns.add(new Column(f.getId().toString(),f.getName(),aggregation,"q".equals(f.getGroupType())));
        }
        var projected=new ArrayList<List<String>>();
        for(var row:rows) {
            if (!(row instanceof Map<?,?> values)) throw AiErrors.error("response_invalid");
            var cells=new ArrayList<String>();
            for(String key:keys) {
                if(!values.containsKey(key)) throw AiErrors.error("scope_changed");
                Object value=values.get(key);
                if (value!=null && !(value instanceof String || value instanceof Number || value instanceof Boolean))
                    throw AiErrors.error("response_invalid");
                String cell=value==null?null:value instanceof java.math.BigDecimal decimal?decimal.stripTrailingZeros().toPlainString():value.toString();
                if (cell!=null && cell.length()>256) cell=cell.substring(0,256)+"…";
                cells.add(cell);
            }
            projected.add(Collections.unmodifiableList(cells));
        }
        return new Preview(title,type,List.copyOf(columns),List.copyOf(projected),rows.size()==LIMIT);
    }
}
