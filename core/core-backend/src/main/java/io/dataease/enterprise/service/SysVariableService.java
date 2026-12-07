package io.dataease.enterprise.service;

import io.dataease.api.permissions.variable.dto.*;
import io.dataease.enterprise.domain.*;
import io.dataease.enterprise.repository.*;
import io.dataease.enterprise.security.EnterpriseAccessService;
import io.dataease.result.PageResult;
import io.dataease.utils.*;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
public class SysVariableService {
    @jakarta.annotation.Resource
    private io.dataease.enterprise.security.DataPolicyRevision dataPolicyRevision;
    private final SysVariableRepository variables;
    private final SysVariableValueRepository values;
    private final UserVariableBindingRepository bindings;
    private final EnterpriseAccessService access;
    private final com.fasterxml.jackson.databind.ObjectMapper scopeJson;

    public SysVariableService(SysVariableRepository variables,SysVariableValueRepository values,
                              UserVariableBindingRepository bindings,EnterpriseAccessService access,com.fasterxml.jackson.databind.ObjectMapper scopeJson){
        this.variables=variables;this.values=values;this.bindings=bindings;this.access=access;this.scopeJson=scopeJson;
    }

    @Transactional
    public SysVariableDto create(SysVariableDto dto){
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        access.requireSystemAdmin();validate(dto,false);
        if(variables.findByName(dto.getName().trim()).isPresent())throw new IllegalArgumentException("系统变量名称已存在");
        SysVariableEntity entity=new SysVariableEntity();entity.setId(IDUtils.snowID());copy(dto,entity);entity.setCreatedAt(System.currentTimeMillis());entity.setUpdatedAt(entity.getCreatedAt());
        return toDto(variables.save(entity));
    }

    @Transactional
    public SysVariableDto edit(SysVariableDto dto){
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        access.requireSystemAdmin();validate(dto,true);SysVariableEntity entity=variables.findById(dto.getId()).orElseThrow();
        variables.findByName(dto.getName().trim()).filter(v->!Objects.equals(v.getId(),dto.getId())).ifPresent(v->{throw new IllegalArgumentException("系统变量名称已存在");});
        boolean sameType=StringUtils.equalsIgnoreCase(entity.getType(),dto.getType());
        if(sameType){
            // The name editor does not send range settings; retain the configured bounds.
            if(dto.getMin()==null)dto.setMin(entity.getMin());
            if(dto.getMax()==null)dto.setMax(entity.getMax());
            if(dto.getStartTime()==null)dto.setStartTime(entity.getStartTime());
            if(dto.getEndTime()==null)dto.setEndTime(entity.getEndTime());
            validate(dto,true);
        }
        if (!sameType) {
            values.deleteByVariableId(entity.getId());
            bindings.deleteByVariableId(entity.getId());
            entity.setScopeConfig(null);
        }
        copy(dto,entity);entity.setUpdatedAt(System.currentTimeMillis());return toDto(variables.save(entity));
    }

    @Transactional
    public void delete(Long id){
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());access.requireSystemAdmin();values.deleteByVariableId(id);bindings.deleteByVariableId(id);variables.deleteById(id);}

    public SysVariableDto detail(Long id){access.requireSystemAdmin();return variables.findById(id).map(this::toDto).orElseThrow();}

    public List<SysVariableDto> query(SysVariableDto request){
        access.requireSystemAdmin();String name=request==null?null:request.getName();String type=request==null?null:request.getType();
        return variables.findAll().stream().filter(v->StringUtils.isBlank(name)||StringUtils.containsIgnoreCase(v.getName(),name))
                .filter(v->StringUtils.isBlank(type)||StringUtils.equalsIgnoreCase(v.getType(),type)).sorted(Comparator.comparing(SysVariableEntity::getName)).map(this::toDto).toList();
    }

    @Transactional
    public SysVariableValueDto createValue(SysVariableValueDto dto){
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        access.requireSystemAdmin();if(dto==null||dto.getSysVariableId()==null)throw new IllegalArgumentException("变量ID不能为空");
        SysVariableEntity variable=variables.findById(dto.getSysVariableId()).orElseThrow();
        if(!"text".equalsIgnoreCase(variable.getType())&&!values.findByVariableIdOrderByIdAsc(variable.getId()).isEmpty())
            throw new IllegalArgumentException("范围已存在，请编辑现有范围");
        validateValue(variable,dto);
        SysVariableValueEntity entity=new SysVariableValueEntity();entity.setId(IDUtils.snowID());copy(dto,entity);return toDto(values.save(entity));
    }

    @Transactional
    public SysVariableValueDto editValue(SysVariableValueDto dto){
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        access.requireSystemAdmin();if(dto==null||dto.getId()==null)throw new IllegalArgumentException("变量值ID不能为空");SysVariableValueEntity entity=values.findById(dto.getId()).orElseThrow();
        if(!Objects.equals(entity.getVariableId(),dto.getSysVariableId()))throw access.forbidden();
        SysVariableEntity variable=variables.findById(entity.getVariableId()).orElseThrow();
        validateValue(variable,dto);copy(dto,entity);return toDto(values.save(entity));
    }

    @Transactional
    public void deleteValue(Long id){
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());access.requireSystemAdmin();deleteValueInternal(id);}

    public List<SysVariableValueDto> selected(Long variableId){access.requireSystemAdmin();return values.findByVariableIdOrderByIdAsc(variableId).stream().map(this::toDto).toList();}

    public PageResult<SysVariableValueDto> page(int page,int size,SysVariableValueDto request){
        access.requireSystemAdmin();Long variableId=request==null?null:request.getSysVariableId();
        List<SysVariableValueDto> result=(variableId==null?values.findAll():values.findByVariableIdOrderByIdAsc(variableId)).stream()
                .filter(v->request==null||StringUtils.isBlank(request.getValue())||StringUtils.containsIgnoreCase(v.getValue(),request.getValue())).map(this::toDto).toList();
        int p=Math.max(1,page),s=Math.max(1,Math.min(500,size)),from=(int)Math.min((long)(p-1)*s,result.size()),to=(int)Math.min((long)from+s,result.size());
        return new PageResult<>(result.subList(from,to),(long)result.size(),PageRequest.of(p-1,s));
    }

    @Transactional
    public void batchDelete(Collection<Long> ids){
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());access.requireSystemAdmin();if(ids!=null)ids.forEach(this::deleteValueInternal);}

    @Transactional
    public void bindUser(Long userId,List<SysVariableValueItem> items){
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        access.requireSystemAdmin();
        bindings.deleteByUserId(userId);
        Set<Long> seen=new HashSet<>();
        for(SysVariableValueItem item:items==null?List.<SysVariableValueItem>of():items){
            if(item==null||item.getVariableId()==null||!item.isValid())continue;
            SysVariableEntity variable=variables.findById(item.getVariableId()).orElseThrow();
            if(!seen.add(variable.getId()))throw new IllegalArgumentException("重复的系统变量绑定");
            validateBinding(variable,item);
            UserVariableBindingEntity entity=new UserVariableBindingEntity();entity.setId(IDUtils.snowID());entity.setUserId(userId);entity.setVariableId(item.getVariableId());
            item.setVariableName(variable.getName());item.setVariableType(variable.getType());
            item.setSysVariableDto(toDto(variable));
            item.setValueList(values.findByVariableIdOrderByIdAsc(variable.getId()).stream().map(this::toDto).toList());
            String resolved=resolve(variable,item);
            if(resolved==null)throw new IllegalArgumentException("系统变量值无效");
            if("text".equalsIgnoreCase(variable.getType()))item.setVariableValue(resolved);
            entity.setResolvedValue(resolved);
            entity.setBindingJson(String.valueOf(JsonUtil.toJSONString(item)));
            bindings.save(entity);
        }
    }

    @Transactional
    void clearUserBindings(Long userId){
        dataPolicyRevision.bump();bindings.deleteByUserId(userId);}

    public List<SysVariableValueItem> userBindings(Long userId){
        List<SysVariableValueItem> result=new ArrayList<>();
        for(UserVariableBindingEntity binding:bindings.findByUserId(userId)){
            Optional<SysVariableEntity> variableOpt=variables.findById(binding.getVariableId());
            if(variableOpt.isEmpty()){
                // Never expose an orphan binding as a valid variable. The stale row can remain for
                // forensic/upgrade recovery, but permission evaluation must not dereference it.
                continue;
            }
            SysVariableEntity variable=variableOpt.get();
            SysVariableValueItem item=JsonUtil.parseObject(binding.getBindingJson(),SysVariableValueItem.class);
            if(item==null)item=new SysVariableValueItem();
            item.setVariableId(binding.getVariableId());
            item.setVariableName(variable.getName());
            item.setVariableType(variable.getType());
            item.setSysVariableDto(toDto(variable));
            item.setValueList(values.findByVariableIdOrderByIdAsc(variable.getId()).stream().map(this::toDto).toList());
            try{
                validateBinding(variable,item);
                String resolved=resolve(variable,item);
                if(resolved==null)throw new IllegalArgumentException("Invalid value");
                if("text".equalsIgnoreCase(variable.getType()))item.setVariableValue(resolved);
                item.setValid(true);
            }catch(IllegalArgumentException invalid){
                // Deleted, changed-type or out-of-range values must never use cached values.
                item.setValid(false);item.setVariableValue(null);
                item.setVariableValueId(null);item.setVariableValueIds(List.of());
            }
            result.add(item);
        }
        return result;
    }

    public record ScopeValue(List<String> valueIds,String value) {}
    public record ScopeConfig(ScopeValue global,Map<String,ScopeValue> organizations) {}

    public ScopeConfig scopes(Long variableId){
        access.requireSystemAdmin();
        return readScopes(variables.findById(variableId).orElseThrow());
    }

    @Transactional
    public void saveScopes(Long variableId,ScopeConfig config){
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        access.requireSystemAdmin();
        if(config==null)throw new IllegalArgumentException("变量作用域不能为空");
        SysVariableEntity variable=variables.findById(variableId).orElseThrow();
        var orgs=config.organizations()==null?Map.<String,ScopeValue>of():config.organizations();
        if(orgs.size()>100)throw new IllegalArgumentException("最多100个组织覆盖值");
        if(config.global()!=null)validateScope(variable,config.global());
        for(var entry:orgs.entrySet()){
            long oid=Long.parseLong(entry.getKey());
            if(oid<=0||!Long.toString(oid).equals(entry.getKey()))throw new IllegalArgumentException("组织ID无效");
            access.requireOrganization(oid);
            validateScope(variable,entry.getValue());
        }
        try{
            String encoded=scopeJson.writeValueAsString(new ScopeConfig(config.global(),orgs));
            if(encoded.length()>16000)throw new IllegalArgumentException("变量作用域配置超长");
            variable.setScopeConfig(encoded);
            variable.setUpdatedAt(System.currentTimeMillis());
            variables.save(variable);
        }catch(com.fasterxml.jackson.core.JsonProcessingException ex){throw new IllegalArgumentException("作用域配置无效",ex);}
    }

    private ScopeConfig readScopes(SysVariableEntity variable){
        if(StringUtils.isBlank(variable.getScopeConfig()))return new ScopeConfig(null,Map.of());
        try{
            var config=scopeJson.readValue(variable.getScopeConfig(),ScopeConfig.class);
            if(config==null)throw new IllegalArgumentException("作用域配置无效");
            return config;
        }catch(com.fasterxml.jackson.core.JsonProcessingException ex){throw new IllegalStateException("作用域配置无法解析",ex);}
    }

    private SysVariableValueItem validateScope(SysVariableEntity variable,ScopeValue value){
        if(value==null)throw new IllegalArgumentException("覆盖值不能为空");
        var item=new SysVariableValueItem();
        item.setVariableId(variable.getId());
        item.setVariableName(variable.getName());
        item.setVariableType(variable.getType());
        item.setSysVariableDto(toDto(variable));
        item.setVariableValueIds(value.valueIds()==null?new ArrayList<>():new ArrayList<>(value.valueIds()));
        item.setVariableValue(value.value());
        item.setValueList(values.findByVariableIdOrderByIdAsc(variable.getId()).stream().map(this::toDto).toList());
        validateBinding(variable,item);
        String resolved=resolve(variable,item);
        if(resolved==null)throw new IllegalArgumentException("变量作用域值无效");
        item.setVariableValue(resolved);
        item.setValid(true);
        return item;
    }

    /** Exact active-organization override; invalid higher-priority values never fall back. */
    static ScopeValue chooseScope(ScopeConfig config,Long organizationId){
        if(config.organizations()!=null&&organizationId!=null&&config.organizations().containsKey(organizationId.toString()))
            return config.organizations().get(organizationId.toString());
        return config.global();
    }

    @Transactional(readOnly=true)
    public List<SysVariableValueItem> effectiveBindings(Long userId,Long organizationId){
        Map<Long,SysVariableValueItem> result=new LinkedHashMap<>();
        for(var explicit:userBindings(userId))result.put(explicit.getVariableId(),explicit);
        for(var variable:variables.findAll()){
            if(result.containsKey(variable.getId()))continue;
            var config=readScopes(variable);
            var chosen=chooseScope(config,organizationId);
            if(chosen==null)continue;
            try{result.put(variable.getId(),validateScope(variable,chosen));}
            catch(IllegalArgumentException invalid){
                var unavailable=new SysVariableValueItem();
                unavailable.setVariableId(variable.getId());
                unavailable.setValid(false);
                result.put(variable.getId(),unavailable);
            }
        }
        return List.copyOf(result.values());
    }

    public Map<Long,Map<String,String>> queryBatch(Collection<Long> userIds){
        access.requireSystemAdmin();
        Map<Long,Map<String,String>> result=new LinkedHashMap<>();
        if(userIds==null||userIds.isEmpty())return result;
        if(userIds.size()>500)throw new IllegalArgumentException("单次最多查询500个用户");
        for(Long uid:new LinkedHashSet<>(userIds)){
            for(SysVariableValueItem item:userBindings(uid)){
                if(!item.isValid())continue;
                result.computeIfAbsent(item.getVariableId(),k->new LinkedHashMap<>()).put(String.valueOf(uid),item.getVariableValue());
            }
        }
        return result;
    }

    private void validateBinding(SysVariableEntity variable,SysVariableValueItem item){
        if("text".equalsIgnoreCase(variable.getType())){
            Set<Long> allowed=new HashSet<>();
            for(SysVariableValueEntity value:values.findByVariableIdOrderByIdAsc(variable.getId()))allowed.add(value.getId());
            LinkedHashSet<String> selected=new LinkedHashSet<>();
            if(item.getVariableValueIds()!=null)selected.addAll(item.getVariableValueIds());
            if(item.getVariableValueId()!=null&&!selected.isEmpty()&&!selected.contains(item.getVariableValueId().toString()))
                throw new IllegalArgumentException("变量单选值与多选值不一致");
            if(selected.isEmpty()&&item.getVariableValueId()!=null)selected.add(item.getVariableValueId().toString());
            if(selected.isEmpty()||selected.size()>100)throw new IllegalArgumentException("请选择变量值");
            for(String id:selected){
                try{if(!allowed.contains(Long.valueOf(id)))throw new IllegalArgumentException("系统变量值不属于当前变量");}
                catch(NumberFormatException e){throw new IllegalArgumentException("系统变量值ID格式错误",e);}
            }
            item.setVariableValueIds(new ArrayList<>(selected));
            if(item.getVariableValueId()==null&&selected.size()==1)item.setVariableValueId(Long.valueOf(selected.iterator().next()));
        }else if("num".equalsIgnoreCase(variable.getType())){
            try{
                if(StringUtils.isBlank(item.getVariableValue()))throw new IllegalArgumentException("数值变量不能为空");
                java.math.BigDecimal n=new java.math.BigDecimal(item.getVariableValue());
                if(variable.getMin()!=null&&n.compareTo(java.math.BigDecimal.valueOf(variable.getMin()))<0||
                        variable.getMax()!=null&&n.compareTo(java.math.BigDecimal.valueOf(variable.getMax()))>0)
                    throw new IllegalArgumentException("数值变量超出范围");
            }catch(NumberFormatException e){throw new IllegalArgumentException("数值变量格式错误",e);}
        }else if("time".equalsIgnoreCase(variable.getType())){
            var time=parseTime(item.getVariableValue());
            var start=optionalTime(variable.getStartTime());
            var end=optionalTime(variable.getEndTime());
            validateTimeRange(start,end);
            if(start!=null&&time.isBefore(start)||end!=null&&time.isAfter(end))
                throw new IllegalArgumentException("时间变量超出范围");
            item.setVariableValue(TIME_FORMAT.format(time));
        }else throw new IllegalArgumentException("未知变量类型");
    }

    private String resolve(SysVariableEntity variable,SysVariableValueItem item){
        if(!"text".equalsIgnoreCase(variable.getType()))return StringUtils.trimToNull(item.getVariableValue());
        Map<String,String> current=new HashMap<>();
        for(SysVariableValueEntity v:values.findByVariableIdOrderByIdAsc(variable.getId()))current.put(v.getId().toString(),v.getValue());
        List<String> selected=item.getVariableValueIds();
        if(selected==null||selected.isEmpty()||selected.stream().anyMatch(id->StringUtils.isBlank(current.get(id))))return null;
        String resolved=String.join(",",selected.stream().map(current::get).toList());
        if(resolved.length()>2048)throw new IllegalArgumentException("系统变量值超出长度限制");
        return resolved;
    }
    private static final java.time.format.DateTimeFormatter TIME_FORMAT =
            java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss",Locale.ROOT)
                    .withResolverStyle(java.time.format.ResolverStyle.STRICT);
    static java.time.LocalDateTime parseTime(String value){
        if(StringUtils.isBlank(value))throw new IllegalArgumentException("时间变量不能为空");
        try{return java.time.LocalDateTime.parse(value.trim(),TIME_FORMAT);}
        catch(java.time.format.DateTimeParseException e){throw new IllegalArgumentException("时间格式必须为 yyyy-MM-dd HH:mm:ss",e);}
    }
    private static java.time.LocalDateTime optionalTime(String value){
        return StringUtils.isBlank(value)?null:parseTime(value);
    }
    static void validateTimeRange(java.time.LocalDateTime start,java.time.LocalDateTime end){
        if(start!=null&&end!=null&&start.isAfter(end))throw new IllegalArgumentException("时间变量范围无效");
    }
    private void validate(SysVariableDto dto,boolean id){
        if(dto==null||id&&dto.getId()==null||StringUtils.isBlank(dto.getName())||dto.getName().trim().length()>128
                ||StringUtils.isBlank(dto.getType())||!Set.of("text","num","time").contains(dto.getType().trim().toLowerCase(Locale.ROOT)))
            throw new IllegalArgumentException("系统变量参数不完整");
        if(dto.getMin()!=null&&dto.getMax()!=null&&dto.getMin()>dto.getMax())throw new IllegalArgumentException("变量范围无效");
        if("time".equalsIgnoreCase(dto.getType().trim()))
            validateTimeRange(optionalTime(dto.getStartTime()),optionalTime(dto.getEndTime()));
    }
    private void deleteValueInternal(Long id){
        var value=values.findById(id).orElseThrow();
        var variable=variables.findById(value.getVariableId()).orElseThrow();
        if(!"text".equalsIgnoreCase(variable.getType())){
            variable.setMin(null);variable.setMax(null);variable.setStartTime(null);variable.setEndTime(null);
            variable.setUpdatedAt(System.currentTimeMillis());variables.save(variable);
        }
        values.delete(value);
    }
    static Long optionalInteger(String value){
        if(StringUtils.isBlank(value))return null;
        try{return Long.valueOf(value.trim());}
        catch(NumberFormatException e){throw new IllegalArgumentException("数值范围必须为整数",e);}
    }
    private void validateValue(SysVariableEntity variable,SysVariableValueDto dto){
        if("text".equalsIgnoreCase(variable.getType())){
            if(StringUtils.isBlank(dto.getValue())||dto.getValue().length()>1024||
                    dto.getValueDesc()!=null&&dto.getValueDesc().length()>1024)throw new IllegalArgumentException("变量值无效");
            dto.setBegin(null);dto.setEnd(null);return;
        }
        if("num".equalsIgnoreCase(variable.getType())){
            Long start=optionalInteger(dto.getBegin()),end=optionalInteger(dto.getEnd());
            if(start!=null&&end!=null&&start>end)throw new IllegalArgumentException("变量范围无效");
            variable.setMin(start);variable.setMax(end);
            dto.setBegin(start==null?null:start.toString());dto.setEnd(end==null?null:end.toString());
        }else if("time".equalsIgnoreCase(variable.getType())){
            var start=optionalTime(dto.getBegin());var end=optionalTime(dto.getEnd());validateTimeRange(start,end);
            dto.setBegin(start==null?null:TIME_FORMAT.format(start));dto.setEnd(end==null?null:TIME_FORMAT.format(end));
            variable.setStartTime(dto.getBegin());variable.setEndTime(dto.getEnd());
        }else throw new IllegalArgumentException("未知变量类型");
        dto.setValue(null);dto.setValueDesc(null);
        variable.setUpdatedAt(System.currentTimeMillis());variables.save(variable);
    }
    private void copy(SysVariableDto dto,SysVariableEntity e){e.setType(dto.getType().trim());e.setName(dto.getName().trim());e.setMin(dto.getMin());e.setMax(dto.getMax());e.setStartTime(dto.getStartTime());e.setEndTime(dto.getEndTime());}
    private SysVariableDto toDto(SysVariableEntity e){SysVariableDto d=new SysVariableDto();d.setId(e.getId());d.setType(e.getType());d.setName(e.getName());d.setMin(e.getMin());d.setMax(e.getMax());d.setStartTime(e.getStartTime());d.setEndTime(e.getEndTime());return d;}
    private void copy(SysVariableValueDto d,SysVariableValueEntity e){e.setVariableId(d.getSysVariableId());e.setValue(d.getValue());e.setValueDesc(d.getValueDesc());e.setBegin(d.getBegin());e.setEnd(d.getEnd());}
    private SysVariableValueDto toDto(SysVariableValueEntity e){SysVariableValueDto d=new SysVariableValueDto();d.setId(e.getId());d.setSysVariableId(e.getVariableId());d.setValue(e.getValue());d.setValueDesc(e.getValueDesc());d.setBegin(e.getBegin());d.setEnd(e.getEnd());return d;}
}
