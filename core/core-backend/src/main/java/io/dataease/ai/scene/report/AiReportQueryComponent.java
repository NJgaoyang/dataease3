package io.dataease.ai.scene.report;

import io.dataease.api.ai.conversation.AiReportPlan;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import io.dataease.extensions.view.dto.ChartViewDTO;
import java.util.*;

/** Native VQuery bindings, modeled on the built-in drag-to-query component defaults. */
final class AiReportQueryComponent {
    private AiReportQueryComponent(){}
    record Built(Map<String,Object> component,ChartViewDTO view){}
    static Built build(Long id,Long dataset,List<AiReportPlan.Selector> selectors,
                       Map<String,DatasetTableFieldDTO> fields,Set<Long> chartIds) {
        return build(id, dataset, selectors, fields, chartIds, null);
    }
    private static Built build(Long id, Long dataset, List<AiReportPlan.Selector> selectors,
                               Map<String, DatasetTableFieldDTO> fields, Set<Long> chartIds, List<String> buttons) {
        var bindings=new ArrayList<Resolved>();
        for(var selector:selectors){
            var checked=new LinkedHashMap<String,String>();
            chartIds.forEach(chart->checked.put(chart.toString(),selector.fieldId()));
            bindings.add(new Resolved(selector,dataset,Objects.requireNonNull(fields.get(selector.fieldId())),checked));
        }
        return buildResolved(id,bindings,buttons);
    }
    private record Resolved(AiReportPlan.Selector selector,Long dataset,DatasetTableFieldDTO field,
                            Map<String,String> checked){}
    static Built buildScoped(Long id,Long primary,List<AiReportPlan.Selector> selectors,
                            Map<String,Map<String,DatasetTableFieldDTO>> scopes,Map<Long,ChartViewDTO> views){
        return buildScoped(id, primary, selectors, scopes, views, null);
    }
    static Built buildScoped(Long id, Long primary, List<AiReportPlan.Selector> selectors,
                             Map<String, Map<String, DatasetTableFieldDTO>> scopes,
                             Map<Long, ChartViewDTO> views, List<String> buttons) {
        var charts=new ArrayList<>(views.values());
        if(selectors.stream().allMatch(s->s.sourceChart()==null))
            return build(id,primary,selectors,scopes.get(primary.toString()),views.keySet(),buttons);
        var resolved=new ArrayList<Resolved>();
        for(var selector:selectors){
            var source=charts.get(selector.sourceChart());
            var field=Objects.requireNonNull(scopes.get(source.getTableId().toString()).get(selector.fieldId()));
            var checked=new LinkedHashMap<String,String>();
            for(var binding:selector.bindings()){
                var target=charts.get(binding.chart());
                var mapped=Objects.requireNonNull(scopes.get(target.getTableId().toString()).get(binding.fieldId()));
                if(!Objects.equals(mapped.getDeType(),field.getDeType()))throw new IllegalArgumentException("invalid binding");
                checked.put(target.getId().toString(),binding.fieldId());
            }
            resolved.add(new Resolved(selector,source.getTableId(),field,checked));
        }
        return buildResolved(id,resolved,buttons);
    }
    private static Built buildResolved(Long id,List<Resolved> bindings,List<String> buttons){
        var conditions=new ArrayList<Map<String,Object>>();
        for(var binding:bindings){
            var selector=binding.selector();
            var field=binding.field();
            var dataset=binding.dataset();
            var checked=binding.checked();
            var ids=List.copyOf(checked.keySet());
            var condition=new LinkedHashMap<String,Object>();
            condition.put("id",UUID.randomUUID().toString().replace("-",""));
            condition.put("name",Objects.toString(field.getName(),"筛选"));
            condition.put("showError",true);
            condition.put("field",Map.of("id",selector.fieldId(),"name",Objects.toString(field.getName(),""),
                    "deType",field.getDeType(),"type",Objects.toString(field.getType(),"")));
            condition.put("dataset",Map.of("id",dataset.toString(),"name","","fields",List.of()));
            condition.put("displayId",selector.fieldId());
            condition.put("sortId",selector.sort()==null?"":selector.fieldId());
            condition.put("sort",Objects.requireNonNullElse(selector.sort(),"asc"));
            condition.put("displayType","date".equals(selector.kind())?"7":String.valueOf(field.getDeType()==3?2:field.getDeType()));
            condition.put("timeGranularity","date");
            condition.put("timeGranularityMultiple","daterange");
            condition.put("timeType","fixed");
            condition.put("relativeToCurrent","custom");
            condition.put("relativeToCurrentType","date");
            condition.put("around","f");
            condition.put("timeNum",0);
            condition.put("required",false);
            condition.put("visible",true);
            condition.put("auto",false);
            condition.put("multiple",Boolean.TRUE.equals(selector.multiple()));
            condition.put("optionValueSource",1);
            boolean first = Boolean.TRUE.equals(selector.defaultFirst());
            condition.put("defaultValueCheck",first);
            condition.put("defaultValueFirstItem",first);
            condition.put("defaultMapValue",List.of());
            condition.put("mapValue",List.of());
            condition.put("valueSource",List.of());
            condition.put("parameters",List.of());
            condition.put("parametersList",List.of());
            condition.put("parametersCheck",false);
            condition.put("checkedFields",ids);
            condition.put("checkedFieldsMap",checked);
            condition.put("checkedFieldsMapArr",Map.of());
            condition.put("checkedFieldsMapStart",Map.of());
            condition.put("checkedFieldsMapEnd",Map.of());
            condition.put("conditionType",0);
            condition.put("conditionValueOperatorF","eq");
            condition.put("conditionValueF","");
            condition.put("conditionValueOperatorS","like");
            condition.put("conditionValueS","");
            condition.put("timeRange",Map.of("intervalType","none","dynamicWindow",false,"maximumSingleQuery",0));
            condition.put("setTimeRange",false);
            condition.put("placeholder","请选择");
            condition.put("resultMode",0);
            condition.put("showEmpty",false);
            condition.put("defaultConditionValueOperatorF","eq");
            condition.put("defaultConditionValueF","");
            condition.put("defaultConditionValueOperatorS","like");
            condition.put("defaultConditionValueS","");
            conditions.add(condition);
        }
        var c=new LinkedHashMap<String,Object>();
        c.put("id",id.toString());
        c.put("component","VQuery");c.put("innerType","VQuery");c.put("name","查询条件");c.put("label","查询条件");
        c.put("icon","icon_search");c.put("canvasId","canvas-main");c.put("isShow",true);c.put("isLock",false);
        c.put("isHang",false);c.put("freeze",false);c.put("editing",false);c.put("canvasActive",false);
        c.put("x",1);c.put("y",1);c.put("sizeX",72);c.put("sizeY",6);
        c.put("matrixStyle",Map.of());c.put("groupStyle",Map.of());c.put("animations",List.of());
        c.put("commonBackground",AiReportDraftService.background());
        c.put("style",Map.of("adaptation","adaptation","width",1200,"height",132,"left",0,"top",0,"rotate",0,"opacity",1));
        c.put("propValue",conditions);
        var style=new LinkedHashMap<String,Object>();
        style.put("show",true);style.put("titleShow",false);style.put("title","");style.put("titleLayout","left");
        style.put("labelShow",true);style.put("labelColor","#1f2329");style.put("layout","horizontal");
        style.put("btnList",buttons==null?List.of("sure","clear"):List.copyOf(buttons));
        style.put("fontSize","14");style.put("fontSizeBtn","14");
        style.put("queryConditionWidth",227);style.put("queryConditionHeight",32);style.put("queryConditionSpacing",16);
        style.put("placeholderShow",true);style.put("placeholderSize",14);style.put("nameboxSpacing",8);
        style.put("btnColor","#3370ff");style.put("labelColorBtn","#ffffff");
        var view=new ChartViewDTO();
        view.setId(id);view.setTitle("查询条件");view.setType("VQuery");view.setRender("antv");view.setChartType("private");view.setIsPlugin(false);
        view.setXAxis(List.of());view.setYAxis(List.of());view.setXAxisExt(List.of());view.setYAxisExt(List.of());
        view.setDrillFields(List.of());view.setExtStack(List.of());view.setExtBubble(List.of());view.setExtLabel(List.of());
        view.setExtTooltip(List.of());view.setExtColor(List.of());view.setViewFields(List.of());
        view.setCustomStyle(Map.of("component",style));view.setCustomAttr(Map.of());view.setSenior(Map.of());
        return new Built(c,view);
    }
}
