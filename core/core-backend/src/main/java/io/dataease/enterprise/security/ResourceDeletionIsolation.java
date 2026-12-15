package io.dataease.enterprise.security;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Conservative dependency proof for deletion under the existing business
 * mutation lock. False positives retain the broad security invalidation.
 * No client request can assert isolation.
 */
@Component
public class ResourceDeletionIsolation {
    private final JdbcTemplate jdbc;
    private static final List<String> CANVASES=List.of("data_visualization_info","snapshot_data_visualization_info");
    private static final List<String> CHARTS=List.of("core_chart_view","snapshot_core_chart_view");

    public ResourceDeletionIsolation(JdbcTemplate jdbc){this.jdbc=jdbc;}

    private boolean exists(String query,Object... args){
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS("+query+")",Boolean.class,args));
    }

    private boolean mentioned(long id, Long excludingCanvas){
        return mentioned(List.of(id),excludingCanvas);
    }

    private boolean mentioned(List<Long> ids, Long excludingCanvas){
        if(ids.isEmpty())return false;
        var predicates=new java.util.StringJoiner(" OR ","(",")");
        List<Object> args=new ArrayList<>();
        for(Long id:ids){
            predicates.add("component_data LIKE ? OR canvas_style_data LIKE ?");
            args.add("%"+id+"%");args.add("%"+id+"%");
        }
        String clause=excludingCanvas==null?"":" AND id<>?";
        if(excludingCanvas!=null)args.add(excludingCanvas);
        for(String table:CANVASES)
            if(exists("SELECT 1 FROM "+table+" WHERE "+predicates+clause,args.toArray()))return true;
        return false;
    }

    /** AI combination definitions are not stored in the native chart tables.
     * Their persisted dataset references must prevent deletion as well. */
    public boolean hasAiDatasetReference(Long id){
        if(id==null||id<=0)return false;
        for(String table:CANVASES){
            var documents=jdbc.queryForList("SELECT component_data FROM "+table
                    +" WHERE component_data LIKE ? AND component_data LIKE ?",String.class,"%AiCombination%","%"+id+"%");
            for(String document:documents){
                try{
                    var definitions=io.dataease.ai.scene.report.AiReportCombinationCanvasService.definitions(document);
                    for(var stage:definitions.values())
                        if(stage.definition().operands().stream().anyMatch(operand->
                                id.toString().equals(operand.operand().datasetId())))return true;
                }catch(RuntimeException malformed){
                    // A malformed legacy configuration containing the candidate
                    // ID must not become an invisible dependency.
                    return true;
                }
            }
        }
        return false;
    }

    /** Caller has already checked the entire subtree for native chart/table references. */
    public boolean independentDatasetOrDatasource(Long id){
        if(id==null||id<=0)return false;
        if(mentioned(id,null))return false;
        for(String table:CHARTS)
            if(exists("SELECT 1 FROM "+table+" WHERE table_id=?",id))return false;
        return true;
    }

    /** Only owned native chart definitions and no incoming references. */
    public boolean independentCanvas(Long id){
        if(id==null||id<=0||mentioned(id,id))return false;
        for(String table:CANVASES){
            var documents=jdbc.query("SELECT canvas_style_data,component_data FROM "+table+" WHERE id=?",
                    (rs,n)->new String[]{rs.getString(1),rs.getString(2)},id);
            for(String[] doc:documents){
                try{
                    if(!io.dataease.utils.MaterialReferences.collect(doc).isEmpty()
                        || !io.dataease.utils.MaterialDocuments.images(doc[0],doc[1]).isEmpty())return false;
                }catch(IllegalArgumentException malformed){return false;}
            }
        }
        for(String table:List.of("visualization_link_jump_info","snapshot_visualization_link_jump_info"))
            if(exists("SELECT 1 FROM "+table+" WHERE target_dv_id=?",id))return false;
        for(String table:CHARTS){
            if(exists("SELECT 1 FROM "+table+" WHERE scene_id=? AND (chart_type IS NULL OR chart_type<>'private'"
                    +" OR data_from IS NULL OR data_from<>'dataset' OR table_id IS NULL OR table_id<=0"
                    +" OR COALESCE(is_plugin,0)<>0 OR copy_id IS NOT NULL OR copy_from IS NOT NULL)",id))return false;
            var chartIds=jdbc.queryForList("SELECT id FROM "+table+" WHERE scene_id=? LIMIT 129",Long.class,id);
            if(chartIds.size()>128)return false;
            if(chartIds.stream().anyMatch(java.util.Objects::isNull)||mentioned(chartIds,id))return false;
            if(!chartIds.isEmpty()){
                String placeholders=String.join(",",java.util.Collections.nCopies(chartIds.size(),"?"));
                List<Object> args=new ArrayList<>();args.add(id);args.addAll(chartIds);args.addAll(chartIds);
                for(String other:CHARTS)
                    if(exists("SELECT 1 FROM "+other+" WHERE scene_id<>? AND (copy_id IN ("+placeholders
                            +") OR copy_from IN ("+placeholders+"))",args.toArray()))return false;
            }
        }
        return true;
    }
}
