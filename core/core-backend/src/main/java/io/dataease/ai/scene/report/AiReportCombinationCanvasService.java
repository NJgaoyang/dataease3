package io.dataease.ai.scene.report;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import io.dataease.ai.support.AiErrors;
import io.dataease.constant.AuthEnum;
import io.dataease.enterprise.security.*;
import io.dataease.permission.util.V3UserUtil;
import io.dataease.utils.IDUtils;
import io.dataease.visualization.dao.auto.mapper.SnapshotDataVisualizationInfoRepository;
import org.springframework.stereotype.Service;
import java.util.*;

/** Saved combination is a configuration-only canvas component, not a single-dataset native chart.
 * Data is always re-queried under the current session; no result is stored in componentData. */
@Service
public class AiReportCombinationCanvasService {
    public static final String TYPE="AiCombination";
    private static final ObjectMapper JSON=new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    public record Definition(List<AiReportCompareService.CombinationOperand> operands,boolean grouped,
                             boolean comparable,String formula){}
    public record Stage(String title,Definition definition){}
    public record Read(String canvasId,String componentId,boolean draft,String groupKey){
        public Read(String canvasId,String componentId,boolean draft){this(canvasId,componentId,draft,null);}
    }
    public record Saved(String title,AiReportCompareService.CombinationResult result){}
    private final AiReportCompareService comparisons;
    private final VisualizationResourceGuard guard;
    private final SnapshotDataVisualizationInfoRepository snapshots;
    private final QueryPolicyGuard policy;
    public AiReportCombinationCanvasService(AiReportCompareService comparisons,VisualizationResourceGuard guard,
                                            SnapshotDataVisualizationInfoRepository snapshots,QueryPolicyGuard policy){
        this.comparisons=comparisons;this.guard=guard;this.snapshots=snapshots;this.policy=policy;
    }
    private static AiReportCompareService.CombinationRequest request(Definition def){
        if(def==null)throw AiErrors.error("invalid");
        // Display preferences cannot supply extra query logic or dynamic fields.
        return new AiReportCompareService.CombinationRequest(def.operands(),def.grouped(),def.comparable(),def.formula(),
                AiReportCompareService.queryAppearance());
    }
    private static String title(String value){
        if(value==null||value.isBlank()||value.length()>80||value.codePoints().anyMatch(Character::isISOControl))
            throw AiErrors.error("invalid");
        return value;
    }
    public static Map<String,Stage> definitions(String canvas){
        if(canvas==null||canvas.isBlank())return Map.of();
        try{
            var root=JSON.readTree(canvas);
            if(root==null||!root.isArray())throw AiErrors.error("invalid");
            var result=new LinkedHashMap<String,Stage>();
            var duplicates=new HashSet<String>();
            scan(root,result,0,new int[]{0},new HashSet<>(),duplicates);
            if(result.keySet().stream().anyMatch(duplicates::contains))throw AiErrors.error("invalid");
            return Collections.unmodifiableMap(result);
        }catch(java.io.IOException malformed){throw AiErrors.error("invalid");}
    }
    private static void scan(JsonNode nodes,Map<String,Stage> result,int depth,int[] count,Set<String> ids,Set<String> duplicates) throws java.io.IOException{
        if(depth>32||!nodes.isArray())throw AiErrors.error("invalid");
        for(var node:nodes){
            if(++count[0]>20000)throw AiErrors.error("invalid");
            String type=node.path("component").asText();
            String id=node.path("id").asText();
            if(!id.isEmpty()&&!ids.add(id))duplicates.add(id);
            if(TYPE.equals(type)){
                AiReportDraftService.parseId(id,false);
                if(depth!=0||result.size()>=4||result.containsKey(id))throw AiErrors.error("invalid");
                var raw=node.path("propValue");
                if(!raw.isObject()||raw.toString().length()>8192)throw AiErrors.error("invalid");
                // Reject unknown attributes, including cached data or client-provided appearance.
                Definition typed=JSON.treeToValue(raw,Definition.class);
                AiReportCompareService.validateShape(request(typed));
                result.put(id,new Stage(title(node.path("name").asText()),typed));
            }else if("Group".equals(type)&&node.path("propValue").isArray())scan(node.path("propValue"),result,depth+1,count,ids,duplicates);
            else if(Set.of("DeTabs","DeScreen").contains(type)&&node.path("propValue").isArray())
                for(var tab:node.path("propValue"))if(tab.path("componentData").isArray())
                    scan(tab.path("componentData"),result,depth+1,count,ids,duplicates);
        }
    }
    /** Called under native business mutation lock on save, publish and copy. */
    public void validateCanvas(String canvas,String type,boolean appImport){
        var definitions=definitions(canvas);
        if(definitions.isEmpty())return;
        if(!"dashboard".equals(type)||appImport)throw AiErrors.error("unsupported");
        for(var stage:definitions.values())comparisons.validateCombination(request(stage.definition()));
    }
    private void requireCanvas(Long id,boolean draft){
        if(V3UserUtil.getLink()!=null)throw AiErrors.error("forbidden");
        var actor=EnterpriseIdentityContext.requireVerifiedActor();
        var canvas=guard.canvas(id,draft?AuthEnum.MANAGE:AuthEnum.READ);
        if(!"dashboard".equals(canvas.getType())||!"leaf".equals(canvas.getNodeType())||
                !Objects.equals(canvas.getOrgId(),actor.organizationId())||
                !draft&&(canvas.getStatus()==null||canvas.getStatus()==0))
            throw AiErrors.error("forbidden");
    }
    public AiReportDraftService.EditorPatch stage(String target,Stage stage){
        Long canvas=AiReportDraftService.parseId(target,false);
        requireCanvas(canvas,true);
        if(stage==null)throw AiErrors.error("invalid");
        title(stage.title());
        comparisons.validateCombination(request(stage.definition()));
        var id=IDUtils.snowID().toString();
        var component=new LinkedHashMap<String,Object>();
        component.put("id",id);component.put("component",TYPE);component.put("innerType",TYPE);
        component.put("name",stage.title());component.put("label",stage.title());component.put("icon","indicator");
        component.put("propValue",stage.definition());component.put("canvasId","canvas-main");
        component.put("x",1);component.put("y",1);component.put("sizeX",72);component.put("sizeY",14);
        component.put("isLock",false);component.put("isShow",true);component.put("isPlugin",false);
        component.put("category","base");component.put("animations",List.of());component.put("events",Map.of());
        component.put("groupStyle",Map.of());component.put("matrixStyle",Map.of());component.put("commonBackground",AiReportDraftService.background());
        component.put("style",Map.of("width",1200,"height",308,"top",0,"left",0,"adaptation","adaptation","rotate",0));
        component.put("inMobile",true);component.put("mx",1);component.put("my",1);component.put("mSizeX",72);component.put("mSizeY",14);
        component.put("mStyle",Map.of("width",360,"height",168,"left",0,"top",0,"rotate",0));
        component.put("mCommonBackground",AiReportDraftService.background());
        try{return new AiReportDraftService.EditorPatch(JSON.writeValueAsString(List.of(component)),Map.of(),null);}
        catch(java.io.IOException malformed){throw AiErrors.error("invalid");}
    }
    private Stage stored(Long canvas,String id,boolean draft){
        requireCanvas(canvas,draft);
        String data;
        if(draft){
            var snapshot=snapshots.findById(canvas).orElseThrow(()->AiErrors.error("forbidden"));
            if(!Objects.equals(snapshot.getOrgId(),EnterpriseIdentityContext.requireVerifiedActor().organizationId())||
                    !"dashboard".equals(snapshot.getType())||!"leaf".equals(snapshot.getNodeType()))throw AiErrors.error("forbidden");
            data=snapshot.getComponentData();
        }else data=guard.canvas(canvas,AuthEnum.READ).getComponentData();
        var stage=definitions(data).get(id);
        if(stage==null)throw AiErrors.error("forbidden");
        return stage;
    }
    public Saved query(Read input) throws Exception{
        return execute(input,false);
    }
    private void requireExport(Long canvas,Definition definition){
        guard.canvas(canvas,AuthEnum.EXPORT_VIEW);
        for(var dataset:datasetIds(definition))guard.dataset(dataset,AuthEnum.EXPORT);
    }
    private static List<Long> datasetIds(Definition def){
        return def.operands().stream().map(item->AiReportDraftService.parseId(item.operand().datasetId(),false))
                .distinct().toList();
    }
    private Saved execute(Read input,boolean exporting) throws Exception{
        if(input==null||exporting&&input.draft())throw AiErrors.error("invalid");
        Long canvas=AiReportDraftService.parseId(input.canvasId(),false);
        AiReportDraftService.parseId(input.componentId(),false);
        var revision=policy.capture();
        var initial=stored(canvas,input.componentId(),input.draft());
        if(exporting)requireExport(canvas,initial.definition());
        var result=input.groupKey()==null?comparisons.combine(request(initial.definition())):
                comparisons.combine(request(initial.definition()),input.groupKey());
        if(!initial.equals(stored(canvas,input.componentId(),input.draft())))throw AiErrors.error("scope_changed");
        if(exporting)requireExport(canvas,initial.definition());
        policy.requireCurrentScoped(revision,datasetIds(initial.definition()));
        JdbcQueryCancellation.requireNotCancelled();
        return new Saved(initial.title(),result);
    }
    public record Drill(String canvasId,String componentId,String groupKey,int operandIndex){}
    private void requireDetail(Long canvas,Definition def){
        guard.canvas(canvas,AuthEnum.EXPORT_DETAIL);
        for(var id:datasetIds(def))guard.dataset(id,AuthEnum.EXPORT);
    }
    public AiReportPreviewService.Preview drill(Drill input) throws Exception{
        if(input==null||input.groupKey()==null||input.operandIndex()<0)throw AiErrors.error("invalid");
        Long canvas=AiReportDraftService.parseId(input.canvasId(),false);
        AiReportDraftService.parseId(input.componentId(),false);
        var snapshot=policy.capture();
        var before=stored(canvas,input.componentId(),false);
        requireDetail(canvas,before.definition());
        var result=comparisons.drill(request(before.definition()),input.groupKey(),input.operandIndex());
        if(!before.equals(stored(canvas,input.componentId(),false)))throw AiErrors.error("scope_changed");
        requireDetail(canvas,before.definition());
        policy.requireCurrentScoped(snapshot,datasetIds(before.definition()));
        JdbcQueryCancellation.requireNotCancelled();
        return result;
    }
    /** Export only the displayed aggregate calculation, never operand detail or cached browser values. */
    public byte[] export(Read input) throws Exception{
        if(input==null||input.draft())throw AiErrors.error("invalid");
        Long canvas=AiReportDraftService.parseId(input.canvasId(),false);
        var snapshot=policy.capture();
        var before=stored(canvas,input.componentId(),false);
        requireExport(canvas,before.definition());
        var saved=execute(input,true);
        byte[] bytes=workbook(saved);
        if(!before.equals(stored(canvas,input.componentId(),false)))throw AiErrors.error("scope_changed");
        requireExport(canvas,before.definition());
        policy.requireCurrentScoped(snapshot,datasetIds(before.definition()));
        JdbcQueryCancellation.requireNotCancelled();
        return bytes;
    }
    static byte[] workbook(Saved saved) throws java.io.IOException{
        // String cells preserve exact decimal precision and never evaluate formula-like labels.
        try(var workbook=new org.apache.poi.xssf.usermodel.XSSFWorkbook();
            var buffer=new java.io.ByteArrayOutputStream()){
            var sheet=workbook.createSheet("组合指标");
            sheet.createRow(0).createCell(0).setCellValue(saved.title());
            sheet.createRow(1).createCell(0).setCellValue("公式："+saved.result().formula());
            var header=sheet.createRow(2);
            header.createCell(0).setCellValue("分组");
            header.createCell(1).setCellValue("组合计算值");
            int index=3;
            for(var row:saved.result().rows()){
                var line=sheet.createRow(index++);
                line.createCell(0).setCellValue(Objects.toString(row.key(),"总量"));
                if(row.calculated()!=null)line.createCell(1).setCellValue(row.calculated());
            }
            sheet.setColumnWidth(0,24*256);sheet.setColumnWidth(1,32*256);
            workbook.write(buffer);
            return buffer.toByteArray();
        }
    }
}
