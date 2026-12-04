package io.dataease.visualization.utils;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.fasterxml.jackson.databind.node.LongNode;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.utils.JsonUtil;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Structural mappings for imported dataset metadata and chart configurations.
 * Never substitute ID substrings in serialized JSON, raw SQL or user values. */
public final class ImportReferenceRemapper {
    private ImportReferenceRemapper() {}

    private static final Set<String> FIELD_OBJECTS=Set.of("field","currentDsFields","parentField","currentField",
            "fields","allFields","dimensionList","quotaList","treeFieldList","viewFields",
            "xAxis","xAxisExt","yAxis","yAxisExt","extStack","extBubble","extLabel","extTooltip",
            "drillFields","extColor","flowMapStartName","flowMapEndName","sortPriority",
            "datasetTableField","datasetTableFieldList");
    private static final Set<String> FIELD_REFS=Set.of("fieldId","displayId","sortId","queryId",
            "sourceField","targetField","sourceFieldId","targetFieldId","sourceFieldActiveId",
            "gaugeMinField","gaugeMaxField","liquidMaxField");
    private static final Set<String> FIELD_ARRAYS=Set.of("currentDsField","fieldIds","treeCheckedList");
    private static final Set<String> BINDINGS=Set.of("checkedFieldsMap","checkedFieldsMapArr","checkedFieldsMapStart",
            "checkedFieldsMapEnd","checkedFieldsMapArrNum","checkedFieldsMapStartNum","checkedFieldsMapEndNum");
    private static final Set<String> LITERALS=Set.of("data","originData","pureData","value","values","defaultValue",
            "selectValue","currentSelectValue","valueSource","defaultMapValue","mapValue","customSort",
            "enumValue","originValue","name","title","description","semanticDescription","sql","query","snapshot",
            "content","label","text","customStyle","customStyleMobile","style","mStyle","commonBackground");
    private static final Pattern FORMULA_TOKEN=Pattern.compile("'(?:''|\\\\.|[^'])*'|\"(?:\"\"|\\\\.|[^\"])*\"|"+
            "`(?:``|\\\\.|[^`])*`|\\[(-?[0-9]+)]");

    public record Ids(Map<Long,Long> groups,Map<Long,Long> tables,Map<Long,Long> fields,
                      Map<Long,Long> sources,Map<Long,Long> views,Map<Long,Long> scenes) {
        public Ids {
            groups=Map.copyOf(groups);tables=Map.copyOf(tables);fields=Map.copyOf(fields);
            sources=Map.copyOf(sources);views=Map.copyOf(views);scenes=Map.copyOf(scenes);
        }
    }

    public static String expression(String value,Map<Long,Long> fields){
        if(value==null||fields.isEmpty())return value;
        Matcher matcher=FORMULA_TOKEN.matcher(value);
        StringBuffer result=new StringBuffer();
        while(matcher.find()){
            String token=matcher.group();
            if(matcher.group(1)!=null){
                Long source=id(TextNode.valueOf(matcher.group(1)));
                Long target=source==null?null:fields.get(source);
                if(target!=null)token="["+target+"]";
            }
            matcher.appendReplacement(result,Matcher.quoteReplacement(token));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    public static String datasetTree(String json,Ids ids,Map<Long,Map<String,String>> physicalNames){
        if(json==null||json.isBlank())return json;
        JsonNode root=parse(json);
        if(!root.isArray())throw invalid();
        rewrite(root,"union",ids,physicalNames);
        return root.toString();
    }

    public static ChartViewDTO chart(ChartViewDTO view,Ids ids){
        if(view==null)throw invalid();
        JsonNode root=parse(String.valueOf(JsonUtil.toJSONString(view)));
        rewrite(root,"chart",ids,Map.of());
        return JsonUtil.parseObject(root.toString(),ChartViewDTO.class);
    }

    public static String canvas(String json,Ids ids){
        if(json==null||json.isBlank())return json;
        JsonNode root=parse(json);
        if(!root.isArray())throw invalid();
        // Chart IDs in canvas components are handled by the dedicated canvas mapper.
        // Only VQuery conditions carry dataset/field bindings in the component model.
        rewriteCanvas(root,ids);
        return root.toString();
    }

    private static void rewriteCanvas(JsonNode root,Ids ids){
        if(!root.isArray())return;
        for(JsonNode node:root){
            if(!(node instanceof ObjectNode component))continue;
            switch(component.path("component").asText()){
                case "VQuery","UserView" -> {
                    if("VQuery".equals(component.path("component").asText())||
                            "VQuery".equals(component.path("innerType").asText())){
                        rewrite(component.path("propValue"),"condition",ids,Map.of());
                        if(component.path("cascade").isArray())for(JsonNode list:component.path("cascade"))
                            if(list.isArray())for(JsonNode entry:list)if(entry instanceof ObjectNode item){
                                JsonNode key=item.path("datasetId");
                                if(key.isTextual()){
                                    String[] parts=key.asText().split("--",-1);
                                    if(parts.length==3){
                                        parts[0]=mapped(TextNode.valueOf(parts[0]),ids.groups()).asText();
                                        parts[2]=mapped(TextNode.valueOf(parts[2]),ids.fields()).asText();
                                        item.put("datasetId",String.join("--",parts));
                                    }
                                }
                                property(item,"fieldId",ids.fields());
                                property(item,"displayId",ids.fields());
                            }
                    }
                }
                case "Group" -> rewriteCanvas(component.path("propValue"),ids);
                case "DeTabs","DeScreen" -> {
                    if(component.path("propValue").isArray())for(JsonNode tab:component.path("propValue"))
                        rewriteCanvas(tab.path("componentData"),ids);
                }
                default -> {}
            }
        }
    }

    public static String visualizationInfo(String json,Long newScene){
        if(json==null||json.isBlank())return json;
        JsonNode parsed=parse(json);
        if(!(parsed instanceof ObjectNode root))throw invalid();
        JsonNode old=root.path("id");
        root.set("id",old.isIntegralNumber()?LongNode.valueOf(newScene):TextNode.valueOf(newScene.toString()));
        return root.toString();
    }

    private static JsonNode parse(String json){
        JsonNode node=JsonUtil.parseObject(json,JsonNode.class);
        if(node==null||node.isNull())throw invalid();
        return node;
    }

    private static void rewrite(JsonNode node,String context,Ids ids,Map<Long,Map<String,String>> physicalNames){
        if(node instanceof ArrayNode array){
            for(JsonNode element:array)rewrite(element,context,ids,physicalNames);
            return;
        }
        if(!(node instanceof ObjectNode object))return;
        Map<Long,Long> identity=switch(context){
            case "chart" -> ids.views();
            case "currentDs","parentDs" -> ids.tables();
            case "dataset" -> ids.groups();
            default -> FIELD_OBJECTS.contains(context)?ids.fields():Map.of();
        };
        Long originalSource=id(object.path("datasourceId"));
        property(object,"id",identity);
        property(object,"datasetGroupId",ids.groups());
        property(object,"datasetTableId",ids.tables());
        property(object,"datasourceId",ids.sources());
        property(object,"chartId",ids.views());
        property(object,"sceneId",ids.scenes());
        if("chart".equals(context)){
            property(object,"tableId",ids.groups());
            property(object,"sourceTableId",ids.groups());
        }
        if("condition".equals(context))property(object,"treeDatasetId",ids.groups());
        if(FIELD_OBJECTS.contains(context)&&object.path("extField").asInt(-1)==2&&object.path("originName").isTextual())
            object.put("originName",expression(object.path("originName").asText(),ids.fields()));
        if(Set.of("currentDs","parentDs").contains(context)){
            Map<String,String> sourceNames=originalSource==null?Map.of():physicalNames.getOrDefault(originalSource,Map.of());
            if(object.path("tableName").isTextual()){
                String old=object.path("tableName").asText();
                if(sourceNames.containsKey(old))object.put("tableName",sourceNames.get(old));
            }
            if(object.path("info").isTextual())object.put("info",tableInfo(object.path("info").asText(),sourceNames));
        }
        var names=new ArrayList<String>();
        object.fieldNames().forEachRemaining(names::add);
        for(String key:names){
            JsonNode child=object.get(key);
            if(LITERALS.contains(key)||Set.of("id","datasetGroupId","datasetTableId","datasourceId","chartId","sceneId",
                    "tableId","sourceTableId","treeDatasetId","originName","info","tableName").contains(key))continue;
            if(FIELD_REFS.contains(key)){
                object.set(key,fieldReference(child,ids));
            }else if(FIELD_ARRAYS.contains(key)&&child instanceof ArrayNode array){
                for(int i=0;i<array.size();i++)array.set(i,fieldReference(array.get(i),ids));
            }else if(BINDINGS.contains(key)&&child instanceof ObjectNode map){
                // Keys are chart IDs (already remapped by canvas copy); values are field IDs.
                var updated=map.objectNode();
                map.fields().forEachRemaining(entry->{
                    JsonNode value=entry.getValue();
                    if(value instanceof ArrayNode array){
                        for(int i=0;i<array.size();i++)array.set(i,fieldReference(array.get(i),ids));
                    }else value=fieldReference(value,ids);
                    updated.set(entry.getKey(),value);
                });
                object.set(key,updated);
            }else if("viewIds".equals(key)&&child instanceof ArrayNode array){
                for(int i=0;i<array.size();i++)array.set(i,mapped(array.get(i),ids.views()));
            }else if("componentId".equals(key)||"sourceViewId".equals(key)||"targetViewId".equals(key)){
                object.set(key,mapped(child,ids.views()));
            }else if("parametersArr".equals(key)&&child instanceof ObjectNode map){
                map.elements().forEachRemaining(value->rewrite(value,"parameters",ids,physicalNames));
            }else if("fields".equals(key)&&child instanceof ObjectNode map&&!map.has("id")){
                map.elements().forEachRemaining(value->rewrite(value,"fields",ids,physicalNames));
            }else if(Set.of("parameters","parametersList","calParams","parametersStart","parametersEnd").contains(key)){
                rewrite(child,"parameters",ids,physicalNames);
            }else if(child.isContainerNode()){
                rewrite(child,key,ids,physicalNames);
            }
        }
        if("parameters".equals(context)&&object.path("id").isTextual())
            object.set("id",parameterReference(object.path("id"),ids.tables()));
    }

    /** Only known table-name properties, not SQL text or descriptions. */
    public static String tableInfo(String value,Map<String,String> names){
        if(value==null||names.isEmpty())return value;
        if(names.containsKey(value))return names.get(value);
        if(!value.stripLeading().startsWith("{"))return value;
        JsonNode node=parse(value);
        if(!(node instanceof ObjectNode object))return value;
        for(String key:List.of("table","tableName","deTableName")){
            JsonNode child=object.path(key);
            if(child.isTextual()&&names.containsKey(child.asText()))object.put(key,names.get(child.asText()));
        }
        return object.toString();
    }

    private static JsonNode fieldReference(JsonNode value,Ids ids){
        JsonNode mapped=mapped(value,ids.fields());
        return mapped==value?parameterReference(value,ids.tables()):mapped;
    }

    private static JsonNode parameterReference(JsonNode value,Map<Long,Long> tables){
        if(!value.isTextual())return value;
        String text=value.textValue();
        int at=text.indexOf("DE");
        if(at<=0)return value;
        Long source=id(TextNode.valueOf(text.substring(0,at)));
        Long target=source==null?null:tables.get(source);
        return target==null?value:TextNode.valueOf(target+text.substring(at));
    }

    private static void property(ObjectNode node,String key,Map<Long,Long> ids){
        if(node.has(key))node.set(key,mapped(node.get(key),ids));
    }

    private static Long id(JsonNode node){
        if(node.isIntegralNumber()&&node.canConvertToLong())return node.longValue();
        if(node.isTextual())try{return Long.valueOf(node.asText());}catch(NumberFormatException ignored){}
        return null;
    }

    private static JsonNode mapped(JsonNode node,Map<Long,Long> ids){
        Long old=id(node);
        Long target=old==null?null:ids.get(old);
        if(target==null)return node;
        return node.isTextual()?TextNode.valueOf(target.toString()):LongNode.valueOf(target);
    }

    private static DEException invalid(){return DEException.of(ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");}
}
