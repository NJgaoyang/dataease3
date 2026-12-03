package io.dataease.enterprise.web;

import io.dataease.api.permissions.org.api.SysOrgApi;
import io.dataease.api.permissions.org.dto.*;
import io.dataease.api.permissions.org.vo.*;
import io.dataease.enterprise.service.OrganizationService;
import io.dataease.model.KeywordRequest;
import io.dataease.result.PageResult;
import org.springframework.web.bind.annotation.*;
import io.dataease.enterprise.security.EnterpriseEndpointAccess;
import static io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.*;

import java.util.List;

@RestController("sysOrgServer")
@RequestMapping("/sys/org")
@EnterpriseEndpointAccess
public class EnterpriseSysOrgServer implements SysOrgApi {
    private final OrganizationService organizations;
    public EnterpriseSysOrgServer(OrganizationService organizations) { this.organizations = organizations; }

    @EnterpriseEndpointAccess(READ)
    @Override public PageResult<SysOrgMemberVO> memberPage(SysOrgMemberRequest request) { return organizations.memberPage(request); }
    @EnterpriseEndpointAccess(READ)
    @Override public List<SysOrgMemberVO> memberCandidates(KeywordRequest request) { return organizations.memberCandidates(request == null ? null : request.getKeyword()); }
    @EnterpriseEndpointAccess(READ)
    @Override public List<SysOrgRoleOptionVO> memberRoleOptions(SysOrgRoleOptionRequest request) { return organizations.roleOptions(request == null ? null : request.getOrgId()); }
    @EnterpriseEndpointAccess(MANAGE)
    @Override public void addMembers(SysOrgMemberAddRequest request) { organizations.addMembers(request); }
    @EnterpriseEndpointAccess(MANAGE)
    @Override public void removeMember(Long userId, Long orgId) { organizations.removeMember(userId, orgId); }
    @EnterpriseEndpointAccess(MANAGE)
    @Override public void switchRole(SysOrgMemberRoleSwitchRequest request) { organizations.switchMemberRole(request); }
}
