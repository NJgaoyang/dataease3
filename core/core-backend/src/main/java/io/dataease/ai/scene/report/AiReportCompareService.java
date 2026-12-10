package io.dataease.ai.scene.report;

import io.dataease.ai.engine.runtime.AiRuntimeManage;
import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.support.AiErrors;
import io.dataease.api.ai.conversation.AiReportPlan;
import io.dataease.dataset.manage.DatasetTableFieldManage;
import io.dataease.enterprise.security.QueryPolicyGuard;
import io.dataease.enterprise.security.JdbcQueryCancellation;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.utils.IDUtils;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import java.time.LocalDate;
import java.util.*;

/** Compare independently authorized scalar aggregates. No raw SQL, cross-dataset join or model data upload. */
@Service
public class AiReportCompareService {
    public record Field(String id,String name,Integer deType,boolean calculated){}
    public record Operand(@NotBlank @Pattern(regexp="[1-9][0-9]{0,18}") String datasetId,
                          @NotBlank @Pattern(regexp="[1-9][0-9]{0,18}") String fieldId,
                          @NotBlank @Pattern(regexp="sum|avg|min|max|count") String aggregation,
                          String dateField,String from,String until){}
    public record Request(@Valid @NotNull Operand current,@Valid @NotNull Operand baseline,
                          boolean comparable,@NotNull @Valid AiReportDraftService.Appearance appearance){}
    public record Value(Operand operand,String fieldName,String value){}
    public record Result(Value current,Value baseline,AiReportNumbers.Comparison comparison){}
    private record Prepared(Long dataset,Operand operand,ChartViewDTO view){}
    private final AiAccess access;
    private final AiRuntimeManage runtime;
    private final AiReportCreateScene reports;
    private final DatasetTableFieldManage fields;
    private final QueryPolicyGuard policy;
    private final AiReportPreviewService previews;
    private final AiReportQueryAdmission admission;
    public AiReportCompareService(AiAccess access,AiRuntimeManage runtime,AiReportCreateScene reports,
                                  DatasetTableFieldManage fields,QueryPolicyGuard policy,AiReportPreviewService previews,
                                  AiReportQueryAdmission admission){
        this.access=access;this.runtime=runtime;this.reports=reports;this.fields=fields;
        this.policy=policy;this.previews=previews;this.admission=admission;
    }
    public List<Field> fields(String datasetId){
        var owner=access.capture();String usage=runtime.usageRevision(owner);
        var snapshot=policy.capture();
        Long dataset=AiReportDraftService.parseId(datasetId,false);
        reports.requireDataset(dataset);
        var result=AiReportFields.allowed(dataset,fields.listFieldsWithPermissions(dataset)).values().stream()
                .filter(f->Set.of(0,1,2,3,4,5,7).contains(f.getDeType()))
                .limit(200).map(f->new Field(f.getId().toString(),AiReportFields.describe(f,"").name(),f.getDeType(),
                        Objects.equals(f.getExtField(),2))).toList();
        verify(owner,usage,snapshot,List.of(dataset));
        return result;
    }
    public Result compare(Request input) throws Exception {
        var owner=access.capture();String usage=runtime.usageRevision(owner);
        try(var permit=admission.acquire(owner)){
            var snapshot=policy.capture();
            // Authorize and validate both operand schemas before any SQL is executed.
            var a=prepare(input.current(),input.appearance());
            var b=prepare(input.baseline(),input.appearance());
            var datasets=new LinkedHashSet<>(List.of(a.dataset(),b.dataset()));
            verify(owner,usage,snapshot,datasets);
            var current=scalar(a.operand(),previews.query(a.view()));
            verify(owner,usage,snapshot,datasets);
            var baseline=scalar(b.operand(),previews.query(b.view()));
            verify(owner,usage,snapshot,datasets);
            var result=input.comparable()?AiReportNumbers.compare(current.value(),baseline.value()):null;
            return new Result(current,baseline,result);
        }
    }
    private void verify(AiAccess.Identity owner,String usage,QueryPolicyGuard.Snapshot snapshot,Collection<Long> datasets){
        JdbcQueryCancellation.requireNotCancelled();
        if(!Objects.equals(owner,access.capture())||!Objects.equals(usage,runtime.usageRevision(owner)))
            throw AiErrors.error("scope_changed");
        for(var dataset:datasets)reports.requireDataset(dataset);
        policy.requireCurrentScoped(snapshot,datasets);
    }
    private Prepared prepare(Operand operand,AiReportDraftService.Appearance appearance){
        if(operand==null||appearance==null)throw AiErrors.error("invalid");
        Long dataset=AiReportDraftService.parseId(operand.datasetId(),false);
        reports.requireDataset(dataset);
        var fresh=fields.listFieldsWithPermissions(dataset);
        if(operand.dateField()!=null){
            var date=AiReportFields.allowed(dataset,fresh).get(operand.dateField());
            if(date==null||!Objects.equals(date.getDeType(),1)||!Objects.equals(date.getExtField(),0))
                throw AiErrors.error("invalid");
        }
        var plan=new AiReportPlan("指标对比",List.of(new AiReportPlan.Chart("indicator","汇总指标",List.of(),
                List.of(new AiReportPlan.Metric(operand.fieldId(),operand.aggregation())),null,null,dateFilters(operand))));
        var create=new AiReportDraftService.Create("comparison","comparison","comparison","comparison","0",
                "{\"dvType\":\"dashboard\"}",List.of(appearance));
        // All fields and expressions come from trusted, currently authorized saved dataset metadata.
        var draft=AiReportDraftService.assemble(create,plan,dataset,0L,fresh,IDUtils::snowID);
        return new Prepared(dataset,operand,draft.getCanvasViewInfo().values().iterator().next());
    }
    static List<AiReportPlan.Filter> dateFilters(Operand operand){
        if(operand.dateField()==null&&operand.from()==null&&operand.until()==null)return List.of();
        if(operand.dateField()==null||operand.from()==null||operand.until()==null||
                !operand.from().matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")||
                !operand.until().matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))throw AiErrors.error("invalid");
        AiReportDraftService.parseId(operand.dateField(),false);
        try{
            var from=LocalDate.parse(operand.from());var until=LocalDate.parse(operand.until());
            if(!from.isBefore(until)||from.getYear()<1900||until.getYear()>2100)throw AiErrors.error("invalid");
        }catch(java.time.DateTimeException malformed){throw AiErrors.error("invalid");}
        return List.of(new AiReportPlan.Filter(operand.dateField(),"ge",operand.from()),
                new AiReportPlan.Filter(operand.dateField(),"lt",operand.until()));
    }
    static Value scalar(Operand operand,AiReportPreviewService.Preview preview){
        if(preview==null||!"indicator".equals(preview.type())||preview.limitReached()||
                preview.columns().size()!=1||preview.rows().size()>1||
                !preview.columns().getFirst().metric()||!Objects.equals(operand.fieldId(),preview.columns().getFirst().id())||
                !Objects.equals(operand.aggregation(),preview.columns().getFirst().aggregation()))
            throw AiErrors.error("response_invalid");
        if(!preview.rows().isEmpty()&&preview.rows().getFirst().size()!=1)throw AiErrors.error("response_invalid");
        String value=preview.rows().isEmpty()?null:preview.rows().getFirst().getFirst();
        if(value!=null&&AiReportNumbers.number(value)==null)throw AiErrors.error("response_invalid");
        return new Value(operand,preview.columns().getFirst().name(),value);
    }
}
