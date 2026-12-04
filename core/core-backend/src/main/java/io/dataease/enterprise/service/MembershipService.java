package io.dataease.enterprise.service;

import io.dataease.enterprise.domain.*;
import io.dataease.enterprise.repository.*;
import io.dataease.enterprise.security.*;
import io.dataease.exception.DEException;
import io.dataease.result.ResultCode;
import io.dataease.utils.IDUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
public class MembershipService {
    @jakarta.annotation.Resource
    private io.dataease.enterprise.security.DataPolicyRevision dataPolicyRevision;
    private final MembershipRepository roleAssignments;
    private final OrgMemberRepository orgMembers;
    private final RoleRepository roles;
    private final UserRepository users;
    private final EnterpriseAccessService access;

    public MembershipService(MembershipRepository roleAssignments, OrgMemberRepository orgMembers,
                             RoleRepository roles, UserRepository users, EnterpriseAccessService access) {
        this.roleAssignments = roleAssignments;
        this.orgMembers = orgMembers;
        this.roles = roles;
        this.users = users;
        this.access = access;
    }

    public List<RoleEntity> rolesFor(Long userId, Long orgId) {
        return roleAssignments.findByUserId(userId).stream()
                .filter(m -> orgId == null || Objects.equals(orgId, m.getOrganizationId()))
                .map(MembershipEntity::getRoleId).map(roles::findById).flatMap(Optional::stream)
                .distinct().toList();
    }

    public List<Long> roleIds(Long userId, Long orgId) {
        return rolesFor(userId, orgId).stream().map(RoleEntity::getId).toList();
    }

    public RoleEntity defaultRole(Long orgId) {
        return roles.findByOrganizationIdOrderByBuiltInDescNameAsc(orgId).stream()
                .filter(r -> r.getTypeCode() == EnterpriseRoles.USER)
                .findFirst().orElseThrow(() -> new DEException(ResultCode.RESOURCE_NOT_EXIST.code(), "组织默认角色不存在"));
    }

    public RoleEntity orgAdminRole(Long orgId) {
        return roles.findByOrganizationIdOrderByBuiltInDescNameAsc(orgId).stream()
                .filter(r -> r.getTypeCode() == EnterpriseRoles.ORG_ADMIN)
                .findFirst().orElseThrow(() -> new DEException(ResultCode.RESOURCE_NOT_EXIST.code(), "组织管理员角色不存在"));
    }

    @Transactional
    public void ensureBuiltInRoles(Long orgId) {
        ensureBuiltInRole(orgId, "普通用户", EnterpriseRoles.USER);
        ensureBuiltInRole(orgId, "数据分析师", EnterpriseRoles.ANALYST);
        ensureBuiltInRole(orgId, "组织管理员", EnterpriseRoles.ORG_ADMIN);
    }

    @Transactional
    public RoleEntity ensureSystemAdminRole() {
        return roles.findByOrganizationIdIsNullOrderByBuiltInDescNameAsc().stream()
                .filter(r -> r.getTypeCode() == EnterpriseRoles.SYSTEM_ADMIN).findFirst()
                .orElseGet(() -> createRole(null, "系统管理员", EnterpriseRoles.SYSTEM_ADMIN, true));
    }

    /** Adds a user to an organization and assigns requested roles; new users get the default role when none is supplied. */
    @Transactional
    public void assign(Long userId, Long orgId, Collection<Long> requestedRoleIds) {
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        access.requireUser(userId);
        access.requireOrganization(orgId);
        access.requireOrganizationAccess(orgId, true);
        protectSystemAdministrator(userId);
        ensureOrgMember(userId, orgId);
        List<Long> roleIds = requestedRoleIds == null || requestedRoleIds.isEmpty()
                ? List.of(defaultRole(orgId).getId())
                : requestedRoleIds.stream().filter(Objects::nonNull).distinct().toList();
        for (Long roleId : roleIds) ensureRoleAssignment(userId, orgId, roleId, false);
    }

    /**
     * Replaces role assignments without changing organization membership.
     * An empty role list is valid: the member remains in core_org_member.
     */
    @Transactional
    public void replace(Long userId, Long orgId, Collection<Long> requestedRoleIds) {
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        access.requireUser(userId);
        access.requireOrganization(orgId);
        access.requireOrganizationAccess(orgId, true);
        protectSystemAdministrator(userId);
        ensureOrgMember(userId, orgId);
        List<Long> next = requestedRoleIds == null ? List.of()
                : requestedRoleIds.stream().filter(Objects::nonNull).distinct().toList();
        List<MembershipEntity> existing = roleAssignments.findByUserId(userId).stream()
                .filter(m -> Objects.equals(m.getOrganizationId(), orgId)).toList();
        for (MembershipEntity assignment : existing) {
            if (!next.contains(assignment.getRoleId())) {
                protectLastAdministrator(userId, orgId, assignment.getRoleId());
                roleAssignments.delete(assignment);
            }
        }
        for (Long roleId : next) ensureRoleAssignment(userId, orgId, roleId, false);
    }

    @Transactional
    public void removeUserFromOrg(Long userId, Long orgId) {
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        access.requireUser(userId);
        access.requireOrganizationAccess(orgId, true);
        protectSystemAdministrator(userId);
        roleAssignments.findByUserId(userId).stream()
                .filter(m -> Objects.equals(m.getOrganizationId(), orgId))
                .forEach(m -> protectLastAdministrator(userId, orgId, m.getRoleId()));
        roleAssignments.deleteByUserIdAndOrganizationId(userId, orgId);
        orgMembers.deleteByUserIdAndOrganizationId(userId, orgId);
    }

    /** Compatibility helper used by authenticated organization/user management flows. */
    @Transactional
    public void ensureMembership(Long userId, Long orgId, Long roleId) {
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        access.requireUser(userId);
        access.requireOrganization(orgId);
        access.requireOrganizationAccess(orgId, true);
        protectSystemAdministrator(userId);
        ensureOrgMember(userId, orgId);
        ensureRoleAssignment(userId, orgId, roleId, false);
    }

    /**
     * Startup-only membership creation. Application bootstrap runs before any request
     * authentication context exists, so it cannot pass the normal system-admin check.
     * The caller must already have created the user, organization and built-in role.
     */
    @Transactional
    public void ensureBootstrapMembership(Long userId, Long orgId, Long roleId) {
        if (EnterpriseIdentityContext.get() != null
                || !Objects.equals(userId, EnterpriseConstants.BOOTSTRAP_ADMIN_USER_ID)
                || !Objects.equals(orgId, EnterpriseConstants.ROOT_ORGANIZATION_ID)) {
            throw access.forbidden();
        }
        UserEntity bootstrapUser = access.requireUser(userId);
        RoleEntity role = access.requireRole(roleId);
        if (!"admin".equals(bootstrapUser.getAccount()) || !role.isBuiltIn()
                || (role.getTypeCode() != EnterpriseRoles.SYSTEM_ADMIN
                    && role.getTypeCode() != EnterpriseRoles.ORG_ADMIN
                    && role.getTypeCode() != EnterpriseRoles.USER)) {
            throw access.forbidden();
        }
        access.requireOrganization(orgId);
        ensureOrgMember(userId, orgId);
        ensureRoleAssignment(userId, orgId, roleId, true);
    }

    @Transactional
    public void ensureOrgMember(Long userId, Long orgId) {
        if (orgMembers.existsByUserIdAndOrganizationId(userId, orgId)) return;
        OrgMemberEntity member = new OrgMemberEntity();
        member.setId(IDUtils.snowID());
        member.setUserId(userId);
        member.setOrganizationId(orgId);
        member.setJoinedAt(System.currentTimeMillis());
        orgMembers.save(member);
    }

    public boolean hasRoleType(Long userId, Long orgId, int type) {
        return rolesFor(userId, orgId).stream().anyMatch(r -> r.getTypeCode() == type);
    }

    public void protectLastAdministrator(Long userId, Long orgId, Long roleId) {
        RoleEntity role = access.requireRole(roleId);
        if (role.getTypeCode() != EnterpriseRoles.ORG_ADMIN && role.getTypeCode() != EnterpriseRoles.SYSTEM_ADMIN) return;
        java.util.stream.Stream<MembershipEntity> assignments =
                role.getTypeCode() == EnterpriseRoles.SYSTEM_ADMIN
                        ? roleAssignments.findByRoleId(roleId).stream()
                        : roleAssignments.findByOrganizationId(orgId).stream()
                            .filter(m -> Objects.equals(m.getRoleId(), roleId));
        long otherEnabledAdmins = assignments
                .filter(m -> !Objects.equals(m.getUserId(), userId))
                .map(MembershipEntity::getUserId).distinct()
                .map(users::findById).flatMap(Optional::stream).filter(u->u.isEnabled()&&!u.isLocked()).count();
        if (otherEnabledAdmins == 0) throw access.forbidden();
    }

    private void protectSystemAdministrator(Long userId) {
        var actor=EnterpriseIdentityContext.require();
        if(!actor.systemAdmin()&&access.isSystemAdmin(userId))throw access.forbidden();
    }

    private void ensureRoleAssignment(Long userId, Long orgId, Long roleId, boolean bootstrap) {
        RoleEntity role = access.requireRole(roleId);
        if (role.getTypeCode() == EnterpriseRoles.SYSTEM_ADMIN) {
            if (!bootstrap && !EnterpriseIdentityContext.require().systemAdmin()) throw access.forbidden();
        } else if (!Objects.equals(role.getOrganizationId(), orgId)) {
            throw access.forbidden();
        }
        if (roleAssignments.existsByUserIdAndOrganizationIdAndRoleId(userId, orgId, roleId)) return;
        MembershipEntity assignment = new MembershipEntity();
        assignment.setId(IDUtils.snowID());
        assignment.setUserId(userId);
        assignment.setOrganizationId(orgId);
        assignment.setRoleId(roleId);
        assignment.setCreatedAt(System.currentTimeMillis());
        roleAssignments.save(assignment);
    }

    private RoleEntity ensureBuiltInRole(Long orgId, String name, int type) {
        return roles.findByOrganizationIdOrderByBuiltInDescNameAsc(orgId).stream()
                .filter(r -> r.getTypeCode() == type).findFirst()
                .orElseGet(() -> createRole(orgId, name, type, true));
    }

    private RoleEntity createRole(Long orgId, String name, int type, boolean builtIn) {
        RoleEntity role = new RoleEntity();
        role.setId(IDUtils.snowID());
        role.setName(name);
        role.setTypeCode(type);
        role.setOrganizationId(orgId);
        role.setBuiltIn(builtIn);
        role.setCreatedAt(System.currentTimeMillis());
        return roles.save(role);
    }
}
