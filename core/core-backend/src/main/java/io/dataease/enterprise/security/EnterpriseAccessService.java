package io.dataease.enterprise.security;

import io.dataease.enterprise.domain.*;
import io.dataease.enterprise.repository.*;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import io.dataease.result.ResultCode;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
public class EnterpriseAccessService {
    @jakarta.annotation.Resource
    private UserSessionRepository sessions;
    private final UserRepository users;
    private final OrganizationRepository organizations;
    private final RoleRepository roles;
    private final MembershipRepository roleAssignments;
    private final OrgMemberRepository orgMembers;

    public EnterpriseAccessService(UserRepository users, OrganizationRepository organizations,
                                   RoleRepository roles, MembershipRepository roleAssignments,
                                   OrgMemberRepository orgMembers) {
        this.users = users;
        this.organizations = organizations;
        this.roles = roles;
        this.roleAssignments = roleAssignments;
        this.orgMembers = orgMembers;
    }

    public UserEntity requireUser(Long id) {
        return users.findById(id).orElseThrow(() -> new DEException(ResultCode.USER_NOT_EXIST.code(), "用户不存在"));
    }
    public UserEntity requireUserInScope(Long id) {
        UserEntity user = requireUser(id);
        EnterpriseIdentityContext.Identity actor = EnterpriseIdentityContext.require();
        if (!actor.systemAdmin() && !Objects.equals(actor.userId(), id)) {
            requireOrganizationAccess(user.getDefaultOrgId(), false);
        }
        return user;
    }

    public OrganizationEntity requireOrganization(Long id) {
        return organizations.findById(id).orElseThrow(() -> new DEException(ResultCode.RESOURCE_NOT_EXIST.code(), "组织不存在"));
    }
    public RoleEntity requireRole(Long id) {
        return roles.findById(id).orElseThrow(() -> new DEException(ResultCode.RESOURCE_NOT_EXIST.code(), "角色不存在"));
    }

    public record AuthenticatedActor(EnterpriseIdentityContext.Identity identity,UserEntity user) {}

    public EnterpriseIdentityContext.Identity identity(EnterpriseJwtService.Claims claims) {
        return authenticate(claims).identity();
    }

    public AuthenticatedActor authenticate(EnterpriseJwtService.Claims claims) {
        UserEntity user = requireUser(claims.userId());
        if (!user.isEnabled() || user.isLocked()) throw new SecurityException("user disabled");
        if(claims.organizationId()==null||!organizations.existsById(claims.organizationId()))
            throw new SecurityException("organization no longer exists");
        var assigned = validAssignments(user.getId());
        boolean systemAdmin = assigned.stream().anyMatch(a -> EnterpriseRoles.systemAdministrator(a.role()));
        if (!systemAdmin && !hasOrganization(user.getId(), claims.organizationId())) {
            throw new SecurityException("organization access revoked");
        }
        var identity = new EnterpriseIdentityContext.Identity(user.getId(), claims.organizationId(),
                systemAdmin, assigned.stream().anyMatch(a -> Objects.equals(a.organizationId(), claims.organizationId())
                        && a.role().getTypeCode() == EnterpriseRoles.ORG_ADMIN),
                claims.sessionId(), claims.mfaVerified(), claims.mobile());
        return new AuthenticatedActor(identity,user);
    }

    /**
     * Recheck the actor against committed membership and account state after a
     * policy mutation lock was acquired. A request authenticated before removal
     * must not create a new owned resource in the removed organization.
     */
    @org.springframework.transaction.annotation.Transactional(readOnly=true,
            propagation=org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void requireFreshActor(EnterpriseIdentityContext.Identity expected) {
        if(expected==null||!expected.mfaVerified())throw forbidden();
        validateLiveIdentity(expected);
    }

    /** For password rotation and MFA enrollment before a fully verified login. */
    @org.springframework.transaction.annotation.Transactional(readOnly=true,
            propagation=org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void requireLiveIdentity(EnterpriseIdentityContext.Identity expected){
        validateLiveIdentity(expected);
    }
    private void validateLiveIdentity(EnterpriseIdentityContext.Identity expected){
        if(expected==null||expected.sessionId()==null)throw forbidden();
        var session=sessions.findById(expected.sessionId()).orElseThrow(this::forbidden);
        if(session.getRevokedAt()!=null||session.getExpiresAt()<=System.currentTimeMillis()
                ||!Objects.equals(expected.userId(),session.getUserId())
                ||!Objects.equals(expected.organizationId(),session.getOrganizationId()))throw forbidden();
        try{
            var current=identity(new EnterpriseJwtService.Claims(expected.userId(),expected.organizationId(),
                    expected.sessionId(),Long.MAX_VALUE,expected.mfaVerified(),expected.mobile()));
            if(!expected.equals(current))throw forbidden();
        }catch(SecurityException ex){throw forbidden();}
    }

    private record AssignedRole(Long organizationId, RoleEntity role) {}

    private List<AssignedRole> validAssignments(Long userId) {
        if (userId == null) return List.of();
        var assignments = roleAssignments.findByUserId(userId);
        Map<Long, RoleEntity> roleIndex = new HashMap<>();
        roles.findAllById(assignments.stream().map(MembershipEntity::getRoleId).distinct().toList())
                .forEach(role -> roleIndex.put(role.getId(), role));
        return assignments.stream()
                .filter(m -> Objects.equals(userId, m.getUserId()))
                .filter(m -> EnterpriseRoles.appliesToAssignment(roleIndex.get(m.getRoleId()), m.getOrganizationId()))
                .map(m -> new AssignedRole(m.getOrganizationId(), roleIndex.get(m.getRoleId())))
                .toList();
    }

    public List<RoleEntity> rolesFor(Long userId, Long orgId) {
        return validAssignments(userId).stream()
                .filter(a -> orgId == null || Objects.equals(a.organizationId(), orgId))
                .map(AssignedRole::role).distinct().toList();
    }

    public List<Long> roleIds(Long userId, Long orgId) {
        return rolesFor(userId, orgId).stream().map(RoleEntity::getId).toList();
    }

    public boolean hasOrganization(Long userId, Long orgId) {
        return orgId != null && orgMembers.existsByUserIdAndOrganizationId(userId, orgId);
    }

    public boolean isSystemAdmin(Long userId) {
        return rolesFor(userId, null).stream().anyMatch(EnterpriseRoles::systemAdministrator);
    }

    public boolean isOrganizationAdmin(Long userId, Long orgId) {
        return orgId != null && rolesFor(userId, orgId).stream()
                .anyMatch(r -> r.getTypeCode() == EnterpriseRoles.ORG_ADMIN);
    }

    public void requireSystemAdmin() {
        if (!EnterpriseIdentityContext.requireVerifiedActor().systemAdmin()) throw forbidden();
    }

    public void requireOrganizationAccess(Long orgId, boolean write) {
        EnterpriseIdentityContext.Identity actor = EnterpriseIdentityContext.requireVerifiedActor();
        if (actor.systemAdmin()) return;
        if (!hasOrganization(actor.userId(), orgId) || !isDescendantOrSelf(orgId, actor.organizationId())) throw forbidden();
        if (write && (!actor.organizationAdmin() || !Objects.equals(actor.organizationId(),orgId))) throw forbidden();
    }

    public boolean isDescendantOrSelf(Long candidate, Long ancestor) {
        if (candidate == null || ancestor == null) return false;
        Set<Long> visited = new HashSet<>();
        Long current = candidate;
        while (current != null && visited.add(current)) {
            if (Objects.equals(current, ancestor)) return true;
            current = organizations.findById(current).map(OrganizationEntity::getParentId).orElse(null);
        }
        return false;
    }

    public DEException forbidden() { return DEException.of(ErrorCategory.FORBIDDEN, "i18n_error_forbidden"); }
}
