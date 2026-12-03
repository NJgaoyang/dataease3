package io.dataease.enterprise.web;

import io.dataease.api.permissions.role.api.RoleApi;
import io.dataease.api.permissions.role.dto.*;
import io.dataease.api.permissions.role.vo.*;
import io.dataease.enterprise.service.RoleService;
import org.springframework.web.bind.annotation.*;
import io.dataease.enterprise.security.EnterpriseEndpointAccess;
import static io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.*;

import java.util.List;

@RestController("roleServer")
@RequestMapping("/role")
@EnterpriseEndpointAccess
public class EnterpriseRoleServer implements RoleApi {
    private final RoleService roles;
    public EnterpriseRoleServer(RoleService roles) { this.roles = roles; }

    @EnterpriseEndpointAccess(READ)
    @Override public List<RoleVO> query() { return roles.query(null); }
    @EnterpriseEndpointAccess(MANAGE)
    @Override public Long create(RoleCreator creator) { return roles.create(creator); }
    @EnterpriseEndpointAccess(MANAGE)
    @Override public void edit(RoleEditor editor) { roles.edit(editor); }
    @EnterpriseEndpointAccess(MANAGE)
    @Override public void mountUser(MountUserRequest request) { roles.mountUsers(request.getRid(), request.getUids()); }
    @EnterpriseEndpointAccess(MANAGE)
    @Override public void unMountUser(UnmountUserRequest request) { roles.unmountUser(request.getRid(), request.getUid()); }
    @EnterpriseEndpointAccess(READ)
    @Override public List<RoleVO> optionForUser(RoleRequest request) { return roles.optionsForUser(request, false); }
    @EnterpriseEndpointAccess(READ)
    @Override public List<RoleVO> selectedForUser(RoleRequest request) { return roles.optionsForUser(request, true); }
    @EnterpriseEndpointAccess(READ)
    @Override public RoleDetailVO detail(Long rid) { return roles.detail(rid); }
    @EnterpriseEndpointAccess(MANAGE)
    @Override public void delete(Long rid) { roles.delete(rid); }
    @EnterpriseEndpointAccess(READ)
    @Override public List<RoleVO> queryWithOid(Long oid) { return roles.query(oid); }
}
