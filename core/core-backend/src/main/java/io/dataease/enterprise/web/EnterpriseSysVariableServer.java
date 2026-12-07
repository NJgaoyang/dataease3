package io.dataease.enterprise.web;

import io.dataease.api.permissions.variable.api.SysVariablesApi;
import io.dataease.api.permissions.variable.dto.*;
import io.dataease.enterprise.service.SysVariableService;
import io.dataease.result.PageResult;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController("sysVariableServer")
@RequestMapping("/sysVariable")
@io.dataease.enterprise.security.EnterpriseEndpointAccess
public class EnterpriseSysVariableServer implements SysVariablesApi {
    private final SysVariableService service;
    public EnterpriseSysVariableServer(SysVariableService service){this.service=service;}
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override public SysVariableDto create(SysVariableDto dto){return service.create(dto);}
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override public SysVariableDto edit(SysVariableDto dto){return service.edit(dto);}
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override public void delete(Long id){service.delete(id);}
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override public SysVariableDto detail(Long id){return service.detail(id);}
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override public List<SysVariableDto> query(SysVariableDto dto){return service.query(dto);}
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override public SysVariableValueDto createValue(SysVariableValueDto dto){return service.createValue(dto);}
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override public SysVariableValueDto editValue(SysVariableValueDto dto){return service.editValue(dto);}
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override public void deleteValue(String id){service.deleteValue(Long.valueOf(id));}
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override public List<SysVariableValueDto> selectVariableValue(Long id){return service.selected(id);}
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override public PageResult<SysVariableValueDto> selectPage(int page,int size,SysVariableValueDto dto){return service.page(page,size,dto);}
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override public void batchDel(List<Long> ids){service.batchDelete(ids);}
    @GetMapping("/scopes/{id}")
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public SysVariableService.ScopeConfig scopes(@PathVariable Long id){return service.scopes(id);}
    @PostMapping("/scopes/{id}")
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public void saveScopes(@PathVariable Long id,@RequestBody SysVariableService.ScopeConfig config){service.saveScopes(id,config);}
    @Override public Map<Long,Map<String,String>> queryBatchSysVariable(List<Long> uids){return service.queryBatch(uids);}
}
