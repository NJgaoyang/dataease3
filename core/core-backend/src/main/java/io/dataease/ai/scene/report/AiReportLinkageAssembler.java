package io.dataease.ai.scene.report;

import io.dataease.api.ai.conversation.AiReportPlan;
import io.dataease.api.visualization.dto.VisualizationLinkageDTO;
import io.dataease.api.visualization.request.VisualizationLinkageRequest;
import io.dataease.api.visualization.vo.VisualizationLinkageFieldVO;
import io.dataease.extensions.view.dto.ChartViewDTO;
import java.util.*;

/** Maps validated plan-local indices to fresh chart identities, never caller-provided resource IDs. */
final class AiReportLinkageAssembler {
    private AiReportLinkageAssembler(){}
    static List<VisualizationLinkageRequest> build(List<AiReportPlan.Linkage> edges,Map<Long,ChartViewDTO> views){
        if(edges==null||edges.isEmpty())return List.of();
        var charts=views.values().stream().filter(v->!"VQuery".equals(v.getType())).toList();
        var requests=new LinkedHashMap<Long,VisualizationLinkageRequest>();
        for(var edge:edges){
            if(edge==null||edge.sourceChart()<0||edge.sourceChart()>=charts.size()||
                    edge.targetChart()<0||edge.targetChart()>=charts.size()||edge.sourceChart()==edge.targetChart())
                throw new IllegalArgumentException("invalid linkage");
            var source=charts.get(edge.sourceChart());var target=charts.get(edge.targetChart());
            Long field=Long.parseLong(edge.fieldId());
            Long targetField=edge.targetFieldId()==null?field:Long.parseLong(edge.targetFieldId());
            if(source.getTableId()==null||target.getTableId()==null||
                    edge.targetFieldId()==null&&!Objects.equals(source.getTableId(),target.getTableId())||
                    source.getXAxis()==null||source.getXAxis().stream().noneMatch(f->Objects.equals(f.getId(),field)))
                throw new IllegalArgumentException("invalid linkage");
            var request=requests.computeIfAbsent(source.getId(),id->{
                var r=new VisualizationLinkageRequest();
                r.setSourceViewId(id);r.setResourceTable("snapshot");
                r.setLinkageInfo(new ArrayList<>());
                return r;
            });
            var dto=new VisualizationLinkageDTO();
            dto.setTargetViewId(target.getId());
            dto.setTargetViewName(target.getTitle());dto.setTargetViewType(target.getType());
            dto.setTableId(target.getTableId());dto.setLinkageActive(true);
            var binding=new VisualizationLinkageFieldVO();
            binding.setSourceField(field);binding.setTargetField(targetField);
            dto.setLinkageFields(List.of(binding));
            request.getLinkageInfo().add(dto);
        }
        return List.copyOf(requests.values());
    }
}
