package io.dataease.enterprise.web;

import io.dataease.api.permissions.variable.api.SysVariablesApi;
import io.dataease.api.permissions.variable.dto.*;
import io.dataease.enterprise.service.SysVariableService;
import io.dataease.result.PageResult;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController("sysVariableServer")
@RequestMapping("/sysVariable")
public class EnterpriseSysVariableServer implements SysVariablesApi {
    private final SysVariableService service;
    public EnterpriseSysVariableServer(SysVariableService service){this.service=service;}
    @Override public SysVariableDto create(SysVariableDto dto){return service.create(dto);}
    @Override public SysVariableDto edit(SysVariableDto dto){return service.edit(dto);}
    @Override public void delete(Long id){service.delete(id);}
    @Override public SysVariableDto detail(Long id){return service.detail(id);}
    @Override public List<SysVariableDto> query(SysVariableDto dto){return service.query(dto);}
    @Override public SysVariableValueDto createValue(SysVariableValueDto dto){return service.createValue(dto);}
    @Override public SysVariableValueDto editValue(SysVariableValueDto dto){return service.editValue(dto);}
    @Override public void deleteValue(String id){service.deleteValue(Long.valueOf(id));}
    @Override public List<SysVariableValueDto> selectVariableValue(Long id){return service.selected(id);}
    @Override public PageResult<SysVariableValueDto> selectPage(int page,int size,SysVariableValueDto dto){return service.page(page,size,dto);}
    @Override public void batchDel(List<Long> ids){service.batchDelete(ids);}
    @GetMapping("/scopes/{id}")
    public SysVariableService.ScopeConfig scopes(@PathVariable Long id){return service.scopes(id);}
    @PostMapping("/scopes/{id}")
    public void saveScopes(@PathVariable Long id,@RequestBody SysVariableService.ScopeConfig config){service.saveScopes(id,config);}
    @Override public Map<Long,Map<String,String>> queryBatchSysVariable(List<Long> uids){return service.queryBatch(uids);}
}
