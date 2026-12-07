package io.dataease.enterprise.service;

import io.dataease.api.permissions.role.dto.*;
import io.dataease.api.permissions.role.vo.*;
import io.dataease.enterprise.domain.*;
import io.dataease.enterprise.repository.*;
import io.dataease.enterprise.security.*;
import io.dataease.utils.IDUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
public class RoleService {
    @jakarta.annotation.Resource
    private io.dataease.enterprise.security.DataPolicyRevision dataPolicyRevision;
    @jakarta.annotation.Resource
    private EnterpriseJwtService sessions;
    private final RoleRepository roles;
    private final MembershipRepository memberships;
    private final EnterpriseAccessService access;
    private final MembershipService membershipService;
    private final ResourceGrantRepository resourceGrants;
    private final RowPolicyRepository rowPolicies;
    private final ColumnPolicyRepository columnPolicies;

    public RoleService(RoleRepository roles, MembershipRepository memberships,
                       EnterpriseAccessService access, MembershipService membershipService,
                       ResourceGrantRepository resourceGrants, RowPolicyRepository rowPolicies,
                       ColumnPolicyRepository columnPolicies) {
        this.roles = roles; this.memberships = memberships; this.access = access; this.membershipService = membershipService;
        this.resourceGrants=resourceGrants; this.rowPolicies=rowPolicies; this.columnPolicies=columnPolicies;
    }

    public List<RoleVO> query(Long orgId) {
        Long scope = orgId == null ? EnterpriseIdentityContext.require().organizationId() : orgId;
        access.requireOrganizationAccess(scope, false);
        List<RoleEntity> values = new ArrayList<>(roles.findByOrganizationIdOrderByBuiltInDescNameAsc(scope));
        if (EnterpriseIdentityContext.require().systemAdmin()) values.addAll(roles.findByOrganizationIdIsNullOrderByBuiltInDescNameAsc());
        return values.stream().map(this::toVo).toList();
    }

    @Transactional
    public Long create(RoleCreator request) {
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        Long orgId = EnterpriseIdentityContext.require().organizationId();
        access.requireOrganizationAccess(orgId, true);
        String name = required(request == null ? null : request.getName(), "角色名称不能为空");
        if (roles.findByNameAndOrganizationId(name, orgId).isPresent()) throw new IllegalArgumentException("角色名称已存在");
        int roleType = EnterpriseRoles.newRoleType(request.getTypeCode());
        RoleEntity role = new RoleEntity();
        role.setId(IDUtils.snowID());
        role.setName(name);
        role.setDescription(request.getDesc());
        role.setOrganizationId(orgId);
        role.setTypeCode(roleType);
        role.setBuiltIn(false);
        role.setCreatedAt(System.currentTimeMillis());
        RoleEntity saved=roles.save(role);
        return saved.getId();
    }

    @Transactional
    public void edit(RoleEditor request) {
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        if (request == null || request.getId() == null) throw new IllegalArgumentException("角色ID不能为空");
        RoleEntity role = access.requireRole(request.getId());
        if (EnterpriseRoles.businessRole(role)) access.requireOrganizationAccess(role.getOrganizationId(), true);
        else requireWritable(role);
        String name = required(request.getName(), "角色名称不能为空");
        if (roles.findByNameAndOrganizationId(name,role.getOrganizationId())
                .filter(existing -> !Objects.equals(existing.getId(),role.getId())).isPresent())
            throw new IllegalArgumentException("角色名称已存在");
        role.setName(name);
        role.setDescription(request.getDesc());
        roles.save(role);
    }

    @Transactional
    public void delete(Long roleId) {
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        RoleEntity role = access.requireRole(roleId);
        requireWritable(role);
        var assignments=memberships.findByRoleId(roleId);
        for(var assignment:assignments){
            protectTarget(assignment.getUserId(),assignment.getOrganizationId());
        }
        // Removing a whole administrator role must leave a different administrator role assigned.
        if(role.getTypeCode()==EnterpriseRoles.ORG_ADMIN&&!assignments.isEmpty()){
            boolean remaining=roles.findByOrganizationIdOrderByBuiltInDescNameAsc(role.getOrganizationId()).stream()
                    .filter(other->!Objects.equals(other.getId(),roleId)&&other.getTypeCode()==EnterpriseRoles.ORG_ADMIN)
                    .anyMatch(other->memberships.findByRoleId(other.getId()).stream()
                            .anyMatch(a->{var u=access.requireUser(a.getUserId());return u.isEnabled()&&!u.isLocked();}));
            if(!remaining)throw access.forbidden();
        }
        for(var assignment:assignments){
            memberships.delete(assignment);
            sessions.revokeOrganization(assignment.getUserId(),assignment.getOrganizationId());
        }
        resourceGrants.deleteBySubjectTypeAndSubjectId("ROLE", roleId);
        rowPolicies.deleteBySubjectTypeAndSubjectId("role", roleId);
        columnPolicies.deleteBySubjectTypeAndSubjectId("role", roleId);
        roles.delete(role);
    }

    @Transactional
    public void mountUsers(Long roleId, Collection<Long> userIds) {
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        RoleEntity role = access.requireRole(roleId);
        Long orgId = role.getOrganizationId() == null ? EnterpriseIdentityContext.require().organizationId() : role.getOrganizationId();
        if (role.getOrganizationId() == null) access.requireSystemAdmin(); else access.requireOrganizationAccess(orgId, true);
        for (Long userId : userIds == null ? List.<Long>of() : userIds) {
            protectTarget(userId,orgId);
            membershipService.assign(userId, orgId, List.of(roleId));
            sessions.revokeOrganization(userId,orgId);
        }
    }

    @Transactional
    public void unmountUser(Long roleId, Long userId) {
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        RoleEntity role = access.requireRole(roleId);
        Long orgId = role.getOrganizationId() == null ? EnterpriseIdentityContext.require().organizationId() : role.getOrganizationId();
        if (role.getOrganizationId() == null) access.requireSystemAdmin(); else access.requireOrganizationAccess(orgId, true);
        protectTarget(userId,orgId);
        membershipService.protectLastAdministrator(userId, orgId, roleId);
        memberships.deleteByUserIdAndOrganizationIdAndRoleId(userId, orgId, roleId);
        sessions.revokeOrganization(userId,orgId);
    }

    private void protectTarget(Long userId,Long orgId){
        access.requireUser(userId);
        if(!access.hasOrganization(userId,orgId))throw access.forbidden();
        if(!EnterpriseIdentityContext.require().systemAdmin()&&access.isSystemAdmin(userId))throw access.forbidden();
    }

    public List<RoleVO> optionsForUser(RoleRequest request, boolean selectedOnly) {
        Long orgId = request == null || request.getOid() == null ? EnterpriseIdentityContext.require().organizationId() : request.getOid();
        access.requireOrganizationAccess(orgId, false);
        if(request!=null&&request.getUid()!=null&&!access.hasOrganization(request.getUid(),orgId))throw access.forbidden();
        Set<Long> selected = request == null || request.getUid() == null ? Set.of()
                : new HashSet<>(membershipService.roleIds(request.getUid(), orgId));
        return query(orgId).stream().filter(role -> selectedOnly == selected.contains(role.getId())).toList();
    }

    public RoleDetailVO detail(Long roleId) {
        RoleEntity role = access.requireRole(roleId);
        if (role.getOrganizationId() == null) access.requireSystemAdmin(); else access.requireOrganizationAccess(role.getOrganizationId(), false);
        RoleDetailVO vo = new RoleDetailVO();
        vo.setId(role.getId()); vo.setName(role.getName()); vo.setTypeCode(EnterpriseRoles.effectiveType(role.getTypeCode())); vo.setDesc(role.getDescription());
        return vo;
    }

    private void requireWritable(RoleEntity role) {
        if (role.isBuiltIn()) throw access.forbidden();
        if (role.getOrganizationId() == null) access.requireSystemAdmin();
        else access.requireOrganizationAccess(role.getOrganizationId(), true);
    }

    private RoleVO toVo(RoleEntity role) {
        RoleVO vo = new RoleVO(); vo.setId(role.getId()); vo.setName(role.getName()); vo.setReadonly(role.isBuiltIn());
        vo.setRoot(EnterpriseRoles.systemAdministrator(role)); vo.setTypeCode(EnterpriseRoles.effectiveType(role.getTypeCode())); return vo;
    }
    private String required(String value, String message) { if (StringUtils.isBlank(value)) throw new IllegalArgumentException(message); return value.trim(); }
}
