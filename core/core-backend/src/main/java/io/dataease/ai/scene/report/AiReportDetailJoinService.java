package io.dataease.ai.scene.report;

import io.dataease.ai.engine.runtime.AiRuntimeManage;
import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.support.AiErrors;
import io.dataease.api.ai.conversation.AiReportPlan;
import io.dataease.api.ai.conversation.AiReportPlan.Filter;
import io.dataease.dataset.manage.DatasetTableFieldManage;
import io.dataease.enterprise.security.JdbcQueryCancellation;
import io.dataease.enterprise.security.QueryPolicyGuard;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.utils.IDUtils;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import java.util.*;

/** Bounded detail join of two complete, independently authorized native detail-table results.
 * Never executes model/client SQL or accesses a provider before its dataset row/column policy. */
@Service
public class AiReportDetailJoinService {
    static final int OUTPUT_LIMIT=200;
    public record Side(@NotBlank @Pattern(regexp="[1-9][0-9]{0,18}") String datasetId,
                       @NotBlank @Pattern(regexp="[1-9][0-9]{0,18}") String key,
                       @NotNull @Size(min=1,max=8) List<@NotBlank String> fields,
                       @Size(max=6) List<@NotNull @Valid Filter> filters){}
    public record Request(@NotNull @Valid Side left,@NotNull @Valid Side right,
                          @NotBlank @Pattern(regexp="inner|left") String mode,boolean confirmed){}
    public record Column(String side,String fieldId,String name){}
    public record Row(boolean matched,List<String> left,List<String> right){}
    public record Result(List<Column> leftColumns,List<Column> rightColumns,int leftRows,int rightRows,
                         String mode,List<Row> rows){}
    private record Prepared(Long dataset,Side side,Integer keyType,ChartViewDTO view){}
    private final AiAccess access;
    private final AiRuntimeManage runtime;
    private final AiReportCreateScene reports;
    private final DatasetTableFieldManage fields;
    private final QueryPolicyGuard policy;
    private final AiReportPreviewService previews;
    private final AiReportQueryAdmission admission;
    public AiReportDetailJoinService(AiAccess access,AiRuntimeManage runtime,AiReportCreateScene reports,
                                     DatasetTableFieldManage fields,QueryPolicyGuard policy,
                                     AiReportPreviewService previews,AiReportQueryAdmission admission){
        this.access=access;this.runtime=runtime;this.reports=reports;this.fields=fields;
        this.policy=policy;this.previews=previews;this.admission=admission;
    }
    public Result join(Request input) throws Exception{
        if(input==null||!input.confirmed()||input.mode()==null||!Set.of("inner","left").contains(input.mode()))
            throw AiErrors.error("invalid");
        var owner=access.capture();var usage=runtime.usageRevision(owner);
        try(var permit=admission.acquire(owner)){
            var snapshot=policy.capture();
            // Both complete schemas and field dependencies must pass before the first SQL.
            var left=prepare(input.left());var right=prepare(input.right());
            if(Objects.equals(left.dataset(),right.dataset())||!Objects.equals(left.keyType(),right.keyType()))
                throw AiErrors.error("invalid");
            var datasets=List.of(left.dataset(),right.dataset());
            verify(owner,usage,snapshot,datasets);
            var a=previews.query(left.view());
            validateProjection(left.side(),a);
            verify(owner,usage,snapshot,datasets);
            var b=previews.query(right.view());
            validateProjection(right.side(),b);
            verify(owner,usage,snapshot,datasets);
            var result=align(a,b,left.keyType(),input.mode());
            verify(owner,usage,snapshot,datasets);
            return result;
        }
    }
    private Prepared prepare(Side side){
        if(side==null||side.fields()==null||side.fields().isEmpty()||side.fields().size()>8||
                !Objects.equals(side.key(),side.fields().getFirst())||new HashSet<>(side.fields()).size()!=side.fields().size())
            throw AiErrors.error("invalid");
        Long dataset=AiReportDraftService.parseId(side.datasetId(),false);
        reports.requireDataset(dataset);
        var fresh=fields.listFieldsWithPermissions(dataset);
        var allowed=AiReportFields.allowed(dataset,fresh);
        for(var field:side.fields()){
            var f=allowed.get(field);
            // Exact physical text/numeric projections only. Native date formatting or derived fields
            // cannot serve as lossless join keys or be passed off as original detail values.
            if(f==null||!Objects.equals(f.getExtField(),0)||!Set.of(0,2,3,5).contains(f.getDeType()))
                throw AiErrors.error("forbidden");
        }
        if(side.filters()!=null){
            if(side.filters().size()>6)throw AiErrors.error("invalid");
            for(var filter:side.filters()){
                if(filter==null)throw AiErrors.error("invalid");
                var f=allowed.get(filter.fieldId());
                if(f==null||!Objects.equals(f.getExtField(),0))throw AiErrors.error("forbidden");
            }
        }
        var keyType=allowed.get(side.key()).getDeType();
        var plan=new AiReportPlan("授权明细关联",List.of(new AiReportPlan.Chart("table-info","明细",
                side.fields(),List.of(),null,null,side.filters())));
        var attr=new LinkedHashMap<String,Object>();
        attr.put("basicStyle",new LinkedHashMap<>(Map.of("tablePageMode","scroll","showSummary",false)));
        attr.put("misc",new LinkedHashMap<>());
        var appearance=new AiReportDraftService.Appearance(attr,new LinkedHashMap<>(),new LinkedHashMap<>());
        var request=new AiReportDraftService.Create("detail-join","detail-join","detail-join","detail-join","0",
                "{\"dvType\":\"dashboard\"}",List.of(appearance));
        var view=AiReportDraftService.assemble(request,plan,dataset,0L,fresh,IDUtils::snowID).getCanvasViewInfo().values().iterator().next();
        view.setSenior(new LinkedHashMap<>());
        return new Prepared(dataset,side,keyType,view);
    }
    private void verify(AiAccess.Identity owner,String usage,QueryPolicyGuard.Snapshot snapshot,List<Long> datasets){
        JdbcQueryCancellation.requireNotCancelled();
        if(!Objects.equals(owner,access.capture())||!Objects.equals(usage,runtime.usageRevision(owner)))
            throw AiErrors.error("scope_changed");
        for(var dataset:datasets)reports.requireDataset(dataset);
        policy.requireCurrentScoped(snapshot,datasets);
    }
    static void validateProjection(Side side,AiReportPreviewService.Preview preview){
        if(preview==null||!"table-info".equals(preview.type())||preview.columns().size()!=side.fields().size())
            throw AiErrors.error("response_invalid");
        if(preview.limitReached()||preview.rows().size()>=AiReportPreviewService.LIMIT)
            throw AiErrors.error("input_limit");
        for(int i=0;i<side.fields().size();i++){
            var column=preview.columns().get(i);
            if(column.metric()||!"none".equals(column.aggregation())||!Objects.equals(column.id(),side.fields().get(i)))
                throw AiErrors.error("scope_changed");
        }
        for(var row:preview.rows()){
            if(row==null||row.size()!=side.fields().size())throw AiErrors.error("response_invalid");
            // Reject preview-truncated values, rather than join or deliver corrupted detail.
            for(var cell:row)if(cell!=null&&cell.length()>256)throw AiErrors.error("response_invalid");
        }
    }
    private static String key(String raw,Integer type){
        // Native detail rendering collapses SQL NULL and empty strings. Refuse
        // ambiguous empty keys instead of joining NULL=NULL or silently dropping "".
        if(raw==null)return null;
        if(raw.isEmpty()||raw.length()>100||raw.codePoints().anyMatch(Character::isISOControl))throw AiErrors.error("response_invalid");
        if(Set.of(2,3).contains(type)){
            var number=AiReportNumbers.number(raw);
            if(number==null)throw AiErrors.error("response_invalid");
            return AiReportNumbers.text(number);
        }
        return raw;
    }
    static Result align(AiReportPreviewService.Preview a,AiReportPreviewService.Preview b,Integer type,String mode){
        if(type==null||!Set.of(0,2,3,5).contains(type)||!Set.of("inner","left").contains(mode))
            throw AiErrors.error("invalid");
        // Preserve source multiplicity; no silent deduplication or inferred key mapping.
        var index=new HashMap<String,List<List<String>>>();
        for(var row:b.rows()){
            String key=key(row.getFirst(),type);
            if(key!=null)index.computeIfAbsent(key,unused->new ArrayList<>()).add(row);
        }
        var rows=new ArrayList<Row>();
        for(var row:a.rows()){
            String key=key(row.getFirst(),type);
            var matched=key==null?List.<List<String>>of():index.getOrDefault(key,List.of());
            if(matched.isEmpty()&&"left".equals(mode))
                rows.add(new Row(false,row,Collections.nCopies(b.columns().size(),null)));
            else for(var right:matched){
                rows.add(new Row(true,row,right));
                if(rows.size()>OUTPUT_LIMIT)throw AiErrors.error("input_limit");
            }
            if(rows.size()>OUTPUT_LIMIT)throw AiErrors.error("input_limit");
        }
        return new Result(columns("left",a),columns("right",b),a.rows().size(),b.rows().size(),mode,List.copyOf(rows));
    }
    private static List<Column> columns(String side,AiReportPreviewService.Preview preview){
        return preview.columns().stream().map(c->new Column(side,c.id(),c.name())).toList();
    }
}
