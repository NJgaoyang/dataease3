package io.dataease.ai.scene.report;

import io.dataease.ai.engine.runtime.AiRuntimeManage;
import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.support.AiErrors;
import io.dataease.api.ai.conversation.AiReportPlan;
import io.dataease.api.chart.ChartDataApi;
import io.dataease.api.chart.request.ChartCalcFieldValidateRequest;
import io.dataease.api.dataset.DatasetTableApi;
import io.dataease.api.visualization.request.DataVisualizationBaseRequest;
import io.dataease.constant.AuthEnum;
import io.dataease.dao.auto.repo.CoreDatasetTableFieldRepository;
import io.dataease.dataset.manage.DatasetTableFieldManage;
import io.dataease.dataset.utils.DatasetUtils;
import io.dataease.enterprise.security.VisualizationResourceGuard;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.extensions.view.dto.ChartViewFieldDTO;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.*;

/** No database write on stage. Native updateCanvas calls prepare after CAS and persists
 * the validated chart-local fields after saving the chart snapshots, in the same transaction.
 * Tickets are bounded, in-memory and scoped to the exact user/session/canvas/chart/field. */
@Service
public class AiReportFormulaCommitService {
    private static final long TTL=2*60*60*1000L;
    private static final int MAX=512, PER_OWNER=48;
    private final Map<String,Pending> pending=new LinkedHashMap<>();
    private record Pending(AiAccess.Identity owner,Long canvas,Long chart,Long dataset,Long field,
                           String name,String expression,String alias,long expires){}
    private final AiAccess access;
    private final AiRuntimeManage runtime;
    private final DatasetTableFieldManage fields;
    private final VisualizationResourceGuard guard;
    private final CoreDatasetTableFieldRepository repository;
    private final ObjectProvider<ChartDataApi> charts;
    private final ObjectProvider<DatasetTableApi> chartFields;
    private final AiReportQueryAdmission admission;
    public AiReportFormulaCommitService(AiAccess access,AiRuntimeManage runtime,DatasetTableFieldManage fields,
            VisualizationResourceGuard guard,CoreDatasetTableFieldRepository repository,
            ObjectProvider<ChartDataApi> charts,ObjectProvider<DatasetTableApi> chartFields,AiReportQueryAdmission admission){
        this.access=access;this.runtime=runtime;this.fields=fields;this.guard=guard;this.repository=repository;
        this.charts=charts;this.chartFields=chartFields;this.admission=admission;
    }
    public synchronized void stage(Long canvas,List<ChartViewFieldDTO> generated){
        if(generated.isEmpty())return;
        var owner=access.capture();runtime.verifyUsage(owner);
        long now=System.currentTimeMillis();
        pending.values().removeIf(p->p.expires()<=now);
        if(generated.size()>12||pending.size()+generated.size()>MAX||
                pending.values().stream().filter(p->p.owner().equals(owner)).count()+generated.size()>PER_OWNER)
            throw AiErrors.error("concurrency");
        for(var field:generated){
            String ticket=UUID.randomUUID().toString();
            pending.put(ticket,new Pending(owner,canvas,field.getChartId(),field.getDatasetGroupId(),field.getId(),
                    field.getName(),field.getOriginName(),field.getDataeaseName(),now+TTL));
            field.setAiFormulaTicket(ticket);
        }
    }
    private synchronized Pending lookup(String ticket){
        var p=pending.get(ticket);
        return p!=null&&p.expires()>System.currentTimeMillis()?p:null;
    }
    private static List<List<ChartViewFieldDTO>> axes(ChartViewDTO view){
        return Arrays.asList(view.getXAxis(),view.getXAxisExt(),view.getYAxis(),view.getYAxisExt(),view.getExtStack(),
                view.getExtBubble(),view.getExtLabel(),view.getExtTooltip(),view.getExtColor(),view.getDrillFields());
    }
    public static boolean hasTickets(DataVisualizationBaseRequest request){
        return request!=null&&request.getCanvasViewInfo()!=null&&request.getCanvasViewInfo().values().stream()
                .filter(Objects::nonNull).flatMap(v->axes(v).stream()).filter(Objects::nonNull)
                .flatMap(Collection::stream).filter(Objects::nonNull).anyMatch(f->f.getAiFormulaTicket()!=null);
    }
    /** Called on decoded axes inside the normal locked draft transaction. */
    public List<ChartViewFieldDTO> prepare(DataVisualizationBaseRequest request,Set<Long> active){
        var owner=access.capture();runtime.verifyUsage(owner);
        if(!"dashboard".equals(request.getType()))throw AiErrors.error("invalid");
        var canvas=guard.canvas(request.getId(),AuthEnum.MANAGE);
        if(!Objects.equals(canvas.getOrgId(),owner.organization()))throw AiErrors.error("forbidden");
        var create=new ArrayList<ChartViewFieldDTO>();
        var seen=new HashSet<Long>();
        for(var entry:request.getCanvasViewInfo().entrySet())
            if(entry.getValue()==null||!Objects.equals(entry.getKey(),entry.getValue().getId()))
                throw AiErrors.error("invalid");
        try(var permit=admission.acquire(owner)){
            for(var view:request.getCanvasViewInfo().values()){
                if(view==null)continue;
                for(var axis:axes(view)){
                    if(axis==null)continue;
                    for(var field:axis){
                        if(field==null||field.getAiFormulaTicket()==null)continue;
                        if(field.getId()==null||field.getId()<=0||!active.contains(view.getId())||axis!=view.getYAxis()||!seen.add(field.getId())||
                                seen.size()>12||!Objects.equals(field.getChartId(),view.getId())||
                                !Objects.equals(field.getDatasetGroupId(),view.getTableId())||
                                !Objects.equals(field.getExtField(),2)||!field.isAgg()||!"q".equals(field.getGroupType())||
                                !"".equals(field.getSummary())||field.getParams()!=null&&!field.getParams().isEmpty())
                            throw AiErrors.error("invalid");
                        guard.checkChartInput(view.getId(),request.getId(),view.getTableId(),true);
                        guard.dataset(view.getTableId(),AuthEnum.USER);
                        var projection=new LinkedHashMap<String,AiReportValidator.Field>();
                        AiReportFields.allowed(view.getTableId(),fields.listFieldsWithPermissions(view.getTableId()))
                                .forEach((id,f)->projection.put(id,AiReportFields.describe(f,"")));
                        var formula=AiReportFormula.validate(new AiReportPlan.Calculation(field.getName(),field.getOriginName()),projection);
                        var canonical=AiReportDraftService.calculatedAxis(formula,field.getId(),view.getId(),view.getTableId());
                        if(!Objects.equals(canonical.getDeType(),field.getDeType())||
                                !Objects.equals(canonical.getDeExtractType(),field.getDeExtractType())||
                                !Objects.equals(canonical.getType(),field.getType())||
                                !Objects.equals(canonical.getFieldShortName(),field.getFieldShortName())||
                                !Boolean.TRUE.equals(field.getChecked()))throw AiErrors.error("invalid");
                        var old=repository.findById(field.getId());
                        // A successful save may leave the ticket in the browser's undo buffer.
                        // Existing exact fields are read-only here, never overwritten.
                        if(old.isPresent()){
                            var stored=old.get();
                            if(!Objects.equals(stored.getChartId(),view.getId())||
                                    stored.getDatasetGroupId()!=null&&!Objects.equals(stored.getDatasetGroupId(),view.getTableId())||
                                    !Objects.equals(stored.getExtField(),2)||!Objects.equals(stored.getOriginName(),field.getOriginName())||
                                    !Objects.equals(stored.getName(),field.getName())||
                                    !Objects.equals(stored.getDataeaseName(),field.getDataeaseName())||
                                    !Objects.equals(stored.getDeType(),field.getDeType()))
                                throw AiErrors.error("scope_changed");
                            field.setAiFormulaTicket(null);
                            continue;
                        }
                        var p=lookup(field.getAiFormulaTicket());
                        if(p==null||!p.owner().equals(owner)||!Objects.equals(p.canvas(),request.getId())||
                                !Objects.equals(p.chart(),view.getId())||!Objects.equals(p.dataset(),view.getTableId())||
                                !Objects.equals(p.field(),field.getId())||!Objects.equals(p.name(),field.getName())||
                                !Objects.equals(p.expression(),field.getOriginName())||!Objects.equals(p.alias(),field.getDataeaseName()))
                            throw AiErrors.error("scope_changed");
                        var validation=new ChartCalcFieldValidateRequest();
                        validation.setChartId(p.chart());validation.setDatasetId(p.dataset());
                        validation.setOriginName(DatasetUtils.getEncode(p.expression()));validation.setParams(List.of());
                        try{charts.getObject().validateCalcField(validation);}
                        catch(Exception failure){throw AiErrors.error("invalid");}
                        create.add(canonical);
                        field.setAiFormulaTicket(null);
                    }
                }
            }
            runtime.verifyUsage(owner);
        }
        return List.copyOf(create);
    }
    /** Only after the draft's chart snapshots are saved; checked exceptions become rollback errors. */
    public void persist(List<ChartViewFieldDTO> generated){
        for(var field:generated){
            var copy=new ChartViewFieldDTO();
            BeanUtils.copyProperties(field,copy);
            try{chartFields.getObject().save(copy);}
            catch(Exception failure){throw AiErrors.error("invalid");}
        }
        if(!generated.isEmpty()&&TransactionSynchronizationManager.isSynchronizationActive()){
            var ids=generated.stream().map(ChartViewFieldDTO::getId).collect(java.util.stream.Collectors.toSet());
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
                @Override public void afterCommit(){
                    synchronized(AiReportFormulaCommitService.this){
                        pending.values().removeIf(p->ids.contains(p.field()));
                    }
                }
            });
        }
    }
}
