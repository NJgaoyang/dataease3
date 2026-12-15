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
    public record GroupRequest(@Valid @NotNull Operand current,@Valid @NotNull Operand baseline,
                               @NotBlank @Pattern(regexp="[1-9][0-9]{0,18}") String currentKey,
                               @NotBlank @Pattern(regexp="[1-9][0-9]{0,18}") String baselineKey,
                               boolean comparable,@NotBlank @Pattern(regexp="sum|difference|product|ratio|percent") String operation,
                               @NotNull @Valid AiReportDraftService.Appearance appearance){}
    public record CombinationOperand(@Valid @NotNull Operand operand,
                                     @Pattern(regexp="[1-9][0-9]{0,18}") String key){}
    public record CombinationRequest(@NotNull @Size(min=2,max=4) List<@NotNull @Valid CombinationOperand> operands,
                                     boolean grouped,boolean comparable,
                                     @NotBlank @Size(max=256) String formula,
                                     @NotNull @Valid AiReportDraftService.Appearance appearance){}
    public record CombinationCell(boolean present,String value){}
    public record CombinationRow(String key,List<CombinationCell> values,String calculated){}
    public record CombinationResult(List<CombinationOperand> operands,boolean grouped,String formula,List<CombinationRow> rows){}
    public record GroupRow(String key,boolean currentPresent,boolean baselinePresent,
                           String current,String baseline,String calculated){}
    public record GroupResult(Operand current,Operand baseline,String currentKey,String baselineKey,
                              String operation,List<GroupRow> rows){}
    public record Value(Operand operand,String fieldName,String value){}
    public record Result(Value current,Value baseline,AiReportNumbers.Comparison comparison){}
    private record Prepared(Long dataset,Operand operand,ChartViewDTO view,Integer keyType){}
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
    /**
     * Aggregate in each authorized native dataset first. Align bounded, unique exact keys.
     * Never join detail rows, send data to a model, return partial groups or infer absent values.
     */
    public GroupResult group(GroupRequest input) throws Exception{
        if(input==null||!input.comparable()||input.currentKey()==null||input.baselineKey()==null||
                input.operation()==null||!Set.of("sum","difference","product","ratio","percent").contains(input.operation()))
            throw AiErrors.error("invalid");
        var owner=access.capture();String usage=runtime.usageRevision(owner);
        try(var permit=admission.acquire(owner)){
            var snapshot=policy.capture();
            var a=prepare(input.current(),input.appearance(),input.currentKey());
            var b=prepare(input.baseline(),input.appearance(),input.baselineKey());
            if(!Objects.equals(a.keyType(),b.keyType()))throw AiErrors.error("invalid");
            var datasets=new LinkedHashSet<>(List.of(a.dataset(),b.dataset()));
            verify(owner,usage,snapshot,datasets);
            var current=groups(a.operand(),input.currentKey(),a.keyType(),previews.query(a.view()));
            verify(owner,usage,snapshot,datasets);
            var baseline=groups(b.operand(),input.baselineKey(),b.keyType(),previews.query(b.view()));
            verify(owner,usage,snapshot,datasets);
            var rows=align(current,baseline,input.operation());
            verify(owner,usage,snapshot,datasets);
            return new GroupResult(a.operand(),b.operand(),input.currentKey(),input.baselineKey(),input.operation(),rows);
        }
    }
    /** Every operand is separately authorized before any query. Only bounded complete aggregates
     * are delivered, and only when the entire request remains authorized. No detail joins or writes. */
    public CombinationResult combine(CombinationRequest input) throws Exception{
        return combine(input,null);
    }
    public CombinationResult combine(CombinationRequest input,String selectedKey) throws Exception{
        var formula=validateShape(input);
        if(selectedKey!=null&&(!input.grouped()||selectedKey.isBlank()||selectedKey.length()>100))
            throw AiErrors.error("invalid");
        var owner=access.capture();String usage=runtime.usageRevision(owner);
        try(var permit=admission.acquire(owner)){
            var snapshot=policy.capture();
            var prepared=prepareCombination(input,selectedKey);
            var datasets=new LinkedHashSet<Long>();
            prepared.forEach(item->datasets.add(item.dataset()));
            verify(owner,usage,snapshot,datasets);
            var aggregates=new ArrayList<Map<String,String>>();
            for(int i=0;i<prepared.size();i++){
                var item=prepared.get(i);
                var preview=previews.query(item.view());
                if(input.grouped()){
                    var values=groups(item.operand(),input.operands().get(i).key(),item.keyType(),preview);
                    // SQL collation may compare differently from the exact application key.
                    // Do not deliver a widened result from a filtered query.
                    if(selectedKey!=null&&values.keySet().stream().anyMatch(k->!k.equals(selectedKey)))
                        throw AiErrors.error("response_invalid");
                    aggregates.add(values);
                }
                else{
                    var value=scalar(item.operand(),preview);
                    var row=new TreeMap<String,String>();
                    if(!preview.rows().isEmpty())row.put("",value.value());
                    aggregates.add(row);
                }
                verify(owner,usage,snapshot,datasets);
            }
            var rows=combineRows(aggregates,input.grouped(),formula);
            verify(owner,usage,snapshot,datasets);
            return new CombinationResult(List.copyOf(input.operands()),input.grouped(),formula.source(),rows);
        }
    }
    /** Drill a single stored operand, never join or infer its underlying rows.
     * Canvas service separately checks detail-export grants for every operand. */
    public AiReportPreviewService.Preview drill(CombinationRequest input,String selectedKey,int index) throws Exception{
        validateShape(input);
        if(!input.grouped()||selectedKey==null||selectedKey.isBlank()||selectedKey.length()>100||
                index<0||index>=input.operands().size())throw AiErrors.error("invalid");
        var owner=access.capture();String usage=runtime.usageRevision(owner);
        try(var permit=admission.acquire(owner)){
            var snapshot=policy.capture();
            var prepared=prepareCombination(input,selectedKey);
            var datasets=prepared.stream().map(Prepared::dataset).distinct().toList();
            var item=prepared.get(index);var selected=input.operands().get(index);
            var operand=item.operand();
            var fresh=fields.listFieldsWithPermissions(item.dataset());
            var allowed=AiReportFields.allowed(item.dataset(),fresh);
            var dimensions=new ArrayList<String>();dimensions.add(selected.key());
            dimensions.add(operand.fieldId());
            if(operand.dateField()!=null&&!dimensions.contains(operand.dateField()))dimensions.add(operand.dateField());
            for(var id:dimensions){
                var f=allowed.get(id);
                if(f==null||!Objects.equals(f.getExtField(),0))throw AiErrors.error("forbidden");
            }
            var filters=new ArrayList<>(dateFilters(operand));
            filters.add(new AiReportPlan.Filter(selected.key(),"eq",selectedKey));
            var plan=new AiReportPlan("分组指标明细",List.of(new AiReportPlan.Chart("table-info","指标明细",
                    dimensions,List.of(),null,null,filters)));
            var appearance=queryAppearance();
            appearance.customAttr().put("basicStyle",new LinkedHashMap<>(Map.of("tablePageMode","scroll","showSummary",false)));
            var create=new AiReportDraftService.Create("drill","drill","drill","drill","0",
                    "{\"dvType\":\"dashboard\"}",List.of(appearance));
            var view=AiReportDraftService.assemble(create,plan,item.dataset(),0L,fresh,IDUtils::snowID)
                    .getCanvasViewInfo().values().iterator().next();
            view.setSenior(Map.of());
            verify(owner,usage,snapshot,datasets);
            var preview=previews.query(view);
            // A collation-expanded predicate cannot deliver details from a different group.
            if(preview==null||!"table-info".equals(preview.type())||preview.columns().size()!=dimensions.size())
                throw AiErrors.error("response_invalid");
            for(int i=0;i<dimensions.size();i++)
                if(preview.columns().get(i).metric()||!Objects.equals(dimensions.get(i),preview.columns().get(i).id()))
                    throw AiErrors.error("response_invalid");
            for(var row:preview.rows()){
                if(row.size()!=dimensions.size())throw AiErrors.error("response_invalid");
                String key=row.getFirst();
                if(Set.of(2,3).contains(item.keyType()))key=AiReportNumbers.text(AiReportNumbers.number(key));
                if(!selectedKey.equals(key))throw AiErrors.error("response_invalid");
            }
            verify(owner,usage,snapshot,datasets);
            return preview;
        }
    }

    static AiReportCombinationFormula validateShape(CombinationRequest input){
        if(input==null||!input.comparable()||input.operands()==null||input.operands().size()<2||input.operands().size()>4)
            throw AiErrors.error("invalid");
        var unique=new HashSet<CombinationOperand>();
        for(var item:input.operands()){
            if(item==null||item.operand()==null||input.grouped()!=(item.key()!=null)||!unique.add(item)||
                    item.operand().aggregation()==null||!Set.of("sum","avg","min","max","count").contains(item.operand().aggregation()))
                throw AiErrors.error("invalid");
            AiReportDraftService.parseId(item.operand().datasetId(),false);
            AiReportDraftService.parseId(item.operand().fieldId(),false);
            if(item.key()!=null)AiReportDraftService.parseId(item.key(),false);
            dateFilters(item.operand());
        }
        return AiReportCombinationFormula.parse(input.formula(),input.operands().size());
    }
    private List<Prepared> prepareCombination(CombinationRequest input,String selectedKey){
        var prepared=new ArrayList<Prepared>();
        Integer keyType=null;
        for(var item:input.operands()){
            var value=prepare(item.operand(),input.appearance(),item.key(),selectedKey);
            if(input.grouped()&&keyType!=null&&!Objects.equals(keyType,value.keyType()))throw AiErrors.error("invalid");
            keyType=value.keyType();prepared.add(value);
        }
        return prepared;
    }
    /** Metadata-only validation for persistent canvas definitions, never executes a query. */
    public void validateCombination(CombinationRequest input){
        validateShape(input);
        var owner=access.capture();String usage=runtime.usageRevision(owner);
        var snapshot=policy.capture();
        var prepared=prepareCombination(input,null);
        verify(owner,usage,snapshot,prepared.stream().map(Prepared::dataset).distinct().toList());
    }
    static List<CombinationRow> combineRows(List<Map<String,String>> aggregates,boolean grouped,AiReportCombinationFormula formula){
        var keys=new TreeSet<String>();
        if(aggregates.size()<2||aggregates.size()>4)throw AiErrors.error("invalid");
        for(var aggregate:aggregates){
            if(aggregate.size()>=AiReportPreviewService.LIMIT||!grouped&&aggregate.keySet().stream().anyMatch(k->!k.isEmpty()))
                throw AiErrors.error("response_invalid");
            keys.addAll(aggregate.keySet());
        }
        if(!grouped)keys.add("");
        var rows=new ArrayList<CombinationRow>();
        for(var key:keys){
            var cells=new ArrayList<CombinationCell>();
            var numbers=new ArrayList<String>();
            for(var aggregate:aggregates){
                String value=aggregate.get(key);
                cells.add(new CombinationCell(aggregate.containsKey(key),value));
                numbers.add(value);
            }
            rows.add(new CombinationRow(grouped?key:null,List.copyOf(cells),formula.evaluate(numbers)));
        }
        return List.copyOf(rows);
    }
    static Map<String,String> groups(Operand operand,String key,Integer type,AiReportPreviewService.Preview preview){
        if(preview==null||!"bar".equals(preview.type())||preview.limitReached()||
                preview.columns().size()!=2||preview.rows().size()>=AiReportPreviewService.LIMIT||
                preview.columns().getFirst().metric()||!Objects.equals(key,preview.columns().getFirst().id())||
                !preview.columns().getLast().metric()||!Objects.equals(operand.fieldId(),preview.columns().getLast().id())||
                !Objects.equals(operand.aggregation(),preview.columns().getLast().aggregation()))
            throw AiErrors.error("response_invalid");
        var result=new TreeMap<String,String>();
        for(var row:preview.rows()){
            if(row==null||row.size()!=2)throw AiErrors.error("response_invalid");
            String value=row.getFirst(),metric=row.getLast();
            // Projection can truncate text cells; reject oversize/empty keys and ambiguous duplicates.
            if(value==null||value.isBlank()||value.length()>100||value.codePoints().anyMatch(Character::isISOControl)||
                    metric!=null&&AiReportNumbers.number(metric)==null)throw AiErrors.error("response_invalid");
            if(Set.of(2,3).contains(type)){
                var number=AiReportNumbers.number(value);
                if(number==null)throw AiErrors.error("response_invalid");
                value=AiReportNumbers.text(number);
                if(value.length()>100)throw AiErrors.error("response_invalid");
            }
            if(result.containsKey(value))throw AiErrors.error("response_invalid");
            result.put(value,metric);
        }
        return Collections.unmodifiableMap(result);
    }
    static List<GroupRow> align(Map<String,String> current,Map<String,String> baseline,String operation){
        if(operation==null||!Set.of("sum","difference","product","ratio","percent").contains(operation)||
                current.size()>=AiReportPreviewService.LIMIT||baseline.size()>=AiReportPreviewService.LIMIT)
            throw AiErrors.error("invalid");
        var keys=new TreeSet<String>();keys.addAll(current.keySet());keys.addAll(baseline.keySet());
        var rows=new ArrayList<GroupRow>();
        for(var key:keys){
            String a=current.get(key),b=baseline.get(key);
            var x=AiReportNumbers.number(a);var y=AiReportNumbers.number(b);
            String calculated=null;
            if(x!=null&&y!=null){
                calculated=switch(operation){
                    case "sum" -> AiReportNumbers.text(x.add(y));
                    case "difference" -> AiReportNumbers.text(x.subtract(y));
                    case "product" -> AiReportNumbers.text(x.multiply(y));
                    case "ratio" -> AiReportNumbers.compare(a,b).ratio();
                    case "percent" -> AiReportNumbers.compare(a,b).percentChange();
                    default -> throw AiErrors.error("invalid");
                };
            }
            rows.add(new GroupRow(key,current.containsKey(key),baseline.containsKey(key),a,b,calculated));
        }
        return List.copyOf(rows);
    }
    private void verify(AiAccess.Identity owner,String usage,QueryPolicyGuard.Snapshot snapshot,Collection<Long> datasets){
        JdbcQueryCancellation.requireNotCancelled();
        if(!Objects.equals(owner,access.capture())||!Objects.equals(usage,runtime.usageRevision(owner)))
            throw AiErrors.error("scope_changed");
        for(var dataset:datasets)reports.requireDataset(dataset);
        policy.requireCurrentScoped(snapshot,datasets);
    }
    private Prepared prepare(Operand operand,AiReportDraftService.Appearance appearance){
        return prepare(operand,appearance,null);
    }
    private Prepared prepare(Operand operand,AiReportDraftService.Appearance appearance,String key){
        return prepare(operand,appearance,key,null);
    }
    private Prepared prepare(Operand operand,AiReportDraftService.Appearance appearance,String key,String selectedKey){
        if(operand==null||appearance==null)throw AiErrors.error("invalid");
        Long dataset=AiReportDraftService.parseId(operand.datasetId(),false);
        reports.requireDataset(dataset);
        var fresh=fields.listFieldsWithPermissions(dataset);
        if(operand.dateField()!=null){
            var date=AiReportFields.allowed(dataset,fresh).get(operand.dateField());
            if(date==null||!Objects.equals(date.getDeType(),1)||!Objects.equals(date.getExtField(),0))
                throw AiErrors.error("invalid");
        }
        Integer keyType=null;
        if(key!=null){
            var f=AiReportFields.allowed(dataset,fresh).get(key);
            if(f==null||!Objects.equals(f.getExtField(),0)||!Set.of(0,2,3,5).contains(f.getDeType())||
                    Objects.equals(key,operand.fieldId()))throw AiErrors.error("invalid");
            keyType=f.getDeType();
        }
        var filters=new ArrayList<>(dateFilters(operand));
        if(selectedKey!=null){
            if(key==null)throw AiErrors.error("invalid");
            if(Set.of(2,3).contains(keyType)){
                var n=AiReportNumbers.number(selectedKey);
                if(n==null||!selectedKey.equals(AiReportNumbers.text(n)))throw AiErrors.error("invalid");
            }
            // The existing plan validator enforces the typed literal allowlist.
            filters.add(new AiReportPlan.Filter(key,"eq",selectedKey));
        }
        var plan=new AiReportPlan("指标对比",List.of(new AiReportPlan.Chart(key==null?"indicator":"bar","汇总指标",
                key==null?List.of():List.of(key),
                List.of(new AiReportPlan.Metric(operand.fieldId(),operand.aggregation())),null,
                key==null?null:"dimension-asc",filters)));
        var create=new AiReportDraftService.Create("comparison","comparison","comparison","comparison","0",
                "{\"dvType\":\"dashboard\"}",List.of(queryAppearance()));
        // All fields and expressions come from trusted, currently authorized saved dataset metadata.
        var draft=AiReportDraftService.assemble(create,plan,dataset,0L,fresh,IDUtils::snowID);
        var view=draft.getCanvasViewInfo().values().iterator().next();
        // This read-only calculation needs no display-derived auxiliary SQL.
        view.setSenior(Map.of());
        return new Prepared(dataset,operand,view,keyType);
    }
    static AiReportDraftService.Appearance queryAppearance(){
        var attr=new LinkedHashMap<String,Object>();
        attr.put("misc",new LinkedHashMap<>());
        return new AiReportDraftService.Appearance(attr,new LinkedHashMap<>(),new LinkedHashMap<>());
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
