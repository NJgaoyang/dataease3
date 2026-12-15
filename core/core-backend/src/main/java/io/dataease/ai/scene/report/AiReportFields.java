package io.dataease.ai.scene.report;

import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import io.dataease.engine.utils.VerifiedFieldExpression;
import java.util.*;
import java.util.regex.Pattern;

/** Select saved, unmasked fields. Derived numeric fields need a second explicit dependency check,
 * including for administrators. Never expose formula text to the model or create a new field here. */
final class AiReportFields {
    private AiReportFields(){}
    private static final Pattern NON_DETAIL=Pattern.compile("(?i)\\b(?:SUM|AVG|MIN|MAX|COUNT|STDDEV|VARIANCE|OVER|ROW_NUMBER|RANK|DENSE_RANK|LAG|LEAD|FIRST_VALUE|LAST_VALUE)\\s*\\(");
    static Map<String,DatasetTableFieldDTO> allowed(Long dataset,List<DatasetTableFieldDTO> input){
        var candidates=new LinkedHashMap<String,DatasetTableFieldDTO>();
        for(var f:input){
            if(f==null||f.getId()==null||f.getChartId()!=null||!Boolean.TRUE.equals(f.getChecked())||
                    Boolean.TRUE.equals(f.getDesensitized())||!Objects.equals(f.getDatasetGroupId(),dataset)||f.getDeType()==null)continue;
            if(Objects.equals(f.getExtField(),0)||Objects.equals(f.getExtField(),2))candidates.put(f.getId().toString(),f);
        }
        var result=new LinkedHashMap<String,DatasetTableFieldDTO>();
        candidates.forEach((id,f)->{
            if(allowed(f,candidates,new HashSet<>(),new int[]{0}))result.put(id,f);
        });
        return result;
    }
    private static boolean allowed(DatasetTableFieldDTO field,Map<String,DatasetTableFieldDTO> candidates,Set<Long> visiting,int[] budget){
        if(field==null||++budget[0]>512)return false;
        if(Objects.equals(field.getExtField(),0))return true;
        if(!Objects.equals(field.getExtField(),2)||!Set.of(2,3).contains(field.getDeType())||
                field.getParams()!=null&&!field.getParams().isEmpty()||visiting.size()>=16||!visiting.add(field.getId()))return false;
        try{
            String formula=field.getOriginName();
            if(formula==null||NON_DETAIL.matcher(formula).find())return false;
            var verified=VerifiedFieldExpression.parse(formula);
            return verified.isPresent()&&!verified.get().fieldIds().isEmpty()&&verified.get().fieldIds().stream()
                    .allMatch(id->allowed(candidates.get(id.toString()),candidates,visiting,budget));
        }finally{visiting.remove(field.getId());}
    }
    static AiReportValidator.Field describe(DatasetTableFieldDTO field,String meaning){
        String name=Objects.toString(field.getName(),"");
        if(name.length()>96)name=name.substring(0,96);
        return new AiReportValidator.Field(field.getId().toString(),name,field.getDeType(),field.getGroupType(),meaning,
                Objects.equals(field.getExtField(),2));
    }
}
