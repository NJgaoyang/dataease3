package io.dataease.enterprise.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.dataease.engine.utils.VerifiedFieldExpression;
import java.util.*;

/** Explicit saved chart field references, including filters and chart-local derived fields. */
final class ChartFieldLineage {
    private ChartFieldLineage(){}
    record ChartField(long id,long chartId,Integer kind,String expression){}
    record References(Set<Long> ids,boolean complete){}

    static References references(ObjectMapper json,List<String> fieldLists,String filter){
        Set<Long> ids=new LinkedHashSet<>();
        boolean complete=true;
        for(String list:fieldLists){
            try{
                JsonNode array=parse(json,list);
                if(array==null||array.isNull())continue;
                if(!array.isArray()||array.size()>1000){complete=false;continue;}
                for(var item:array){
                    if(!item.isObject()||!add(item.get("id"),ids))complete=false;
                }
            }catch(Exception e){complete=false;}
        }
        try{
            var tree=parse(json,filter);
            if(tree!=null&&!tree.isNull()&&!filter(tree,ids,0,new int[]{0}))complete=false;
        }catch(Exception e){complete=false;}
        return new References(Set.copyOf(ids),complete);
    }

    private static JsonNode parse(ObjectMapper json,String value)throws Exception{
        if(value==null||value.isBlank())return null;
        if(value.length()>2_000_000)throw new IllegalArgumentException("Chart metadata limit");
        return json.readTree(value);
    }
    private static boolean add(JsonNode id,Set<Long> result){
        if(id==null||!(id.isTextual()||id.isIntegralNumber()))return false;
        try{
            long value=Long.parseLong(id.asText());
            if(value==-1L)return true; // synthetic row count
            if(value<=0||!Long.toString(value).equals(id.asText())||result.size()>=1000&&!result.contains(value))return false;
            result.add(value);
            return true;
        }catch(NumberFormatException e){return false;}
    }
    private static boolean filter(JsonNode node,Set<Long> result,int depth,int[] count){
        if(depth>24||!node.isObject()||++count[0]>1000)return false;
        var items=node.get("items");
        if(items==null||items.isNull())return true;
        if(!items.isArray())return false;
        boolean valid=true;
        for(var item:items){
            if(++count[0]>1000)return false;
            if("item".equals(item.path("type").asText()))valid&=add(item.get("fieldId"),result);
            else if("tree".equals(item.path("type").asText())&&item.hasNonNull("subTree"))
                valid&=filter(item.get("subTree"),result,depth+1,count);
            else valid=false;
        }
        return valid;
    }

    static Optional<Set<Long>> datasetDependencies(long reference,long chart,Set<Long> dataset,
                                                    Map<Long,ChartField> local){
        return resolve(reference,chart,dataset,local,new HashSet<>(),new int[]{0});
    }
    private static Optional<Set<Long>> resolve(long reference,long chart,Set<Long> dataset,
                                               Map<Long,ChartField> local,Set<Long> path,int[] budget){
        if(++budget[0]>500||path.size()>=32)return Optional.empty();
        if(dataset.contains(reference))return Optional.of(Set.of(reference));
        var field=local.get(reference);
        if(field==null||field.chartId()!=chart||field.kind()==null||!path.add(reference))return Optional.empty();
        try{
            Set<Long> refs;
            if(field.kind()==2){
                var parsed=VerifiedFieldExpression.parse(field.expression());
                if(parsed.isEmpty())return Optional.empty();
                refs=parsed.get().fieldIds();
            }else if(field.kind()==3&&field.expression()!=null&&field.expression().matches("-?[0-9]+")){
                try{refs=Set.of(Long.parseLong(field.expression()));}catch(NumberFormatException e){return Optional.empty();}
            }else return Optional.empty();
            Set<Long> result=new LinkedHashSet<>();
            for(long ref:refs){
                var sources=resolve(ref,chart,dataset,local,path,budget);
                if(sources.isEmpty())return Optional.empty();
                result.addAll(sources.get());
                if(result.size()>100)return Optional.empty();
            }
            return Optional.of(Set.copyOf(result));
        }finally{path.remove(reference);}
    }
}
