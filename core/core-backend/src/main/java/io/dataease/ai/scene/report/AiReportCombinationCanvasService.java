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
    public record Read(String canvasId,String componentId,boolean draft){}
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
                new AiReportDraftService.Appearance(new LinkedHashMap<>(Map.of("misc",new LinkedHashMap<>())),new LinkedHashMap<>(),new LinkedHashMap<>()));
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
        if(input==null)throw AiErrors.error("invalid");
        Long canvas=AiReportDraftService.parseId(input.canvasId(),false);
        AiReportDraftService.parseId(input.componentId(),false);
        var revision=policy.capture();
        var initial=stored(canvas,input.componentId(),input.draft());
        var result=comparisons.combine(request(initial.definition()));
        // A concurrent save/publish/delete must not deliver the previous configuration.
        if(!initial.equals(stored(canvas,input.componentId(),input.draft())))throw AiErrors.error("scope_changed");
        policy.requireCurrentScoped(revision,initial.definition().operands().stream().map(item->
                AiReportDraftService.parseId(item.operand().datasetId(),false)).distinct().toList());
        JdbcQueryCancellation.requireNotCancelled();
        return new Saved(initial.title(),result);
    }
}
