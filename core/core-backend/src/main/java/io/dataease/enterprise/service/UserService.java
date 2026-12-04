package io.dataease.enterprise.service;

import io.dataease.api.permissions.role.dto.UserRequest;
import io.dataease.api.permissions.user.bo.UserOrgItem;
import io.dataease.api.permissions.user.dto.*;
import io.dataease.api.permissions.user.vo.*;
import io.dataease.enterprise.domain.*;
import io.dataease.enterprise.repository.*;
import io.dataease.enterprise.security.*;
import io.dataease.permission.model.V3BaseUser;
import io.dataease.permission.util.V3UserUtil;
import io.dataease.result.PageResult;
import io.dataease.utils.IDUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
public class UserService {
    @jakarta.annotation.Resource
    private io.dataease.enterprise.security.DataPolicyRevision dataPolicyRevision;
    private final UserRepository users;
    private final UserSecurityRepository security;
    private final OrganizationRepository organizations;
    private final MembershipRepository memberships;
    private final OrgMemberRepository orgMembers;
    private final MembershipService membershipService;
    private final EnterpriseAccessService access;
    private final EnterpriseJwtService sessions;
    private final PasswordEncoder passwords;
    private final PasswordPolicy passwordPolicy;
    private final SysVariableService sysVariables;
    private final ResourceRepository resources;
    private final ResourceGrantRepository resourceGrants;
    private final RowPolicyRepository rowPolicies;
    private final ColumnPolicyRepository columnPolicies;
    private final MfaChallengeRepository mfaChallenges;

    public UserService(UserRepository users, UserSecurityRepository security, OrganizationRepository organizations,
                       MembershipRepository memberships, OrgMemberRepository orgMembers,
                       MembershipService membershipService, EnterpriseAccessService access,
                       EnterpriseJwtService sessions, PasswordEncoder passwords, PasswordPolicy passwordPolicy,
                       SysVariableService sysVariables, ResourceRepository resources,
                       ResourceGrantRepository resourceGrants, RowPolicyRepository rowPolicies,
                       ColumnPolicyRepository columnPolicies, MfaChallengeRepository mfaChallenges) {
        this.users=users; this.security=security; this.organizations=organizations; this.memberships=memberships;
        this.orgMembers=orgMembers; this.membershipService=membershipService; this.access=access; this.sessions=sessions; this.passwords=passwords;
        this.passwordPolicy=passwordPolicy; this.sysVariables=sysVariables; this.resources=resources;
        this.resourceGrants=resourceGrants; this.rowPolicies=rowPolicies; this.columnPolicies=columnPolicies;
        this.mfaChallenges=mfaChallenges;
    }

    @Transactional
    public UserCredentialVO create(UserCreator request) {
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        if (request == null) throw new IllegalArgumentException("用户不能为空");
        if(request instanceof PlatformUserCreator)throw io.dataease.exception.DEException.of(
                io.dataease.exception.ErrorCategory.NOT_FOUND,"i18n_error_resource_not_found");
        String account = required(request.getAccount(), "账号不能为空");
        if (users.findByAccountIgnoreCase(account).isPresent()) throw new IllegalArgumentException("账号已存在");
        Long orgId = request.getDefaultOid() == null ? EnterpriseIdentityContext.require().organizationId() : request.getDefaultOid();
        access.requireOrganizationAccess(orgId, true);
        String password = TemporaryCredential.generate();
        passwordPolicy.validateInitial(password);
        UserEntity user = new UserEntity();
        long now = System.currentTimeMillis();
        user.setId(IDUtils.snowID()); user.setAccount(account); user.setName(StringUtils.defaultIfBlank(request.getName(), account).trim());
        user.setPasswordHash(passwords.encode(password)); user.setEmail(request.getEmail()); user.setPhonePrefix(request.getPhonePrefix());
        user.setPhone(request.getPhone()); user.setEnabled(!Boolean.FALSE.equals(request.getEnable())); user.setDefaultOrgId(orgId);
        user.setOrigin(0); user.setCreatedAt(now); user.setUpdatedAt(now);
        users.save(user);
        UserSecurityEntity state = new UserSecurityEntity(); state.setUserId(user.getId()); TemporaryCredential.issue(state,now); security.save(state);
        membershipService.assign(user.getId(), orgId, request.getRoleIds());
        if (EnterpriseIdentityContext.require().systemAdmin()) {
            sysVariables.bindUser(user.getId(), request.getVariables());
        } else if (request.getVariables() != null && request.getVariables().stream().anyMatch(v -> v != null && v.isValid())) {
            throw access.forbidden();
        }
        return new UserCredentialVO(user.getId().toString(),user.getAccount(),password,state.getTemporaryExpiresAt());
    }

    @Transactional
    public void edit(UserEditor request, boolean selfOnly) {
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        if (request == null || request.getId() == null) throw new IllegalArgumentException("用户ID不能为空");
        EnterpriseIdentityContext.Identity actor = EnterpriseIdentityContext.require();
        UserEntity user = users.findByIdForUpdate(request.getId()).orElseThrow(access::forbidden);
        if (selfOnly) {
            if (!Objects.equals(actor.userId(), user.getId())) throw access.forbidden();
            // These directory attributes are also inputs to row-level system variables.
            // An authenticated user cannot grant themselves data access by editing them.
            if (request.getName() != null && !Objects.equals(request.getName(), user.getName())
                    || request.getEmail() != null && !Objects.equals(request.getEmail(), user.getEmail())
                    || request.getPhone() != null && !Objects.equals(request.getPhone(), user.getPhone())
                    || request.getPhonePrefix() != null && !Objects.equals(request.getPhonePrefix(), user.getPhonePrefix())) {
                throw access.forbidden();
            }
            return;
        } else {
            requireManage(user);
        }
        user.setName(StringUtils.defaultIfBlank(request.getName(), user.getName()).trim());
        user.setEmail(request.getEmail()); user.setPhonePrefix(request.getPhonePrefix()); user.setPhone(request.getPhone());
        if (!selfOnly && request.getDefaultOid() != null && !Objects.equals(request.getDefaultOid(), user.getDefaultOrgId())) {
            access.requireOrganizationAccess(request.getDefaultOid(), true);
            user.setDefaultOrgId(request.getDefaultOid());
            membershipService.assign(user.getId(), user.getDefaultOrgId(), List.of());
        }
        if (!selfOnly && request.getEnable() != null) {
            if (!request.getEnable()) protectAdmin(user.getId());
            user.setEnabled(request.getEnable());
        }
        user.setUpdatedAt(System.currentTimeMillis()); users.save(user);
        if (!selfOnly && request.getRoleIds() != null) membershipService.replace(user.getId(), user.getDefaultOrgId(), request.getRoleIds());
        // User variables are global assignments, not organization-local profile attributes.
        if (actor.systemAdmin() && request.getVariables() != null) sysVariables.bindUser(user.getId(), request.getVariables());
        sessions.revokeUser(user.getId());
    }

    @Transactional
    public void delete(Long userId) {
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        UserEntity user = users.findByIdForUpdate(userId).orElseThrow(access::forbidden); requireManage(user); protectAdmin(userId);
        EnterpriseIdentityContext.Identity actor=EnterpriseIdentityContext.require();
        if(Objects.equals(actor.userId(),userId))throw new IllegalArgumentException("不能删除当前登录用户");

        if(!resources.findByOwnerId(userId).isEmpty())
            throw new IllegalStateException("该用户仍拥有BI资源，请先明确转移资源所有者");

        sessions.revokeUser(userId);
        mfaChallenges.deleteByUserId(userId);
        resourceGrants.deleteBySubjectTypeAndSubjectId("USER",userId);
        rowPolicies.deleteBySubjectTypeAndSubjectId("user",userId);
        columnPolicies.deleteBySubjectTypeAndSubjectId("user",userId);
        memberships.findByUserId(userId).forEach(memberships::delete);
        orgMembers.deleteByUserId(userId);
        sysVariables.clearUserBindings(userId);
        security.deleteById(userId); users.delete(user);
    }

    @Transactional
    public void enable(EnableSwitchRequest request) {
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        UserEntity user = users.findByIdForUpdate(request.getId()).orElseThrow(access::forbidden); requireManage(user);
        if (Boolean.FALSE.equals(request.getEnable())) protectAdmin(user.getId());
        user.setEnabled(Boolean.TRUE.equals(request.getEnable())); user.setUpdatedAt(System.currentTimeMillis()); users.save(user);
        if (!user.isEnabled()) sessions.revokeUser(user.getId());
    }

    @Transactional
    public void unlock(Long userId) {
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        UserEntity user=users.findByIdForUpdate(userId).orElseThrow(access::forbidden); requireManage(user);
        user.setLocked(false); user.setLockedUntil(null); user.setFailedAttempts(0); user.setUpdatedAt(System.currentTimeMillis()); users.save(user);
    }

    @Transactional
    public UserCredentialVO resetPassword(Long userId) {
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        UserEntity user=users.findByIdForUpdate(userId).orElseThrow(access::forbidden); requireManage(user);
        String password=TemporaryCredential.generate();
        passwordPolicy.validateInitial(password);
        long now=System.currentTimeMillis();
        user.setPasswordHash(passwords.encode(password)); user.setUpdatedAt(now); users.save(user);
        UserSecurityEntity state=securityState(userId);
        TemporaryCredential.issue(state,now); state.setPasswordChangedAt(null);
        state.setMfaFailedAttempts(0); state.setMfaFailureWindow(0); security.save(state);
        mfaChallenges.deleteByUserId(userId);
        sessions.revokeUser(userId);
        return new UserCredentialVO(userId.toString(),user.getAccount(),password,state.getTemporaryExpiresAt());
    }

    @Transactional
    public void modifyPassword(ModifyPwdRequest request) {
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        if (request == null) throw new IllegalArgumentException("密码请求不能为空");
        Long userId=EnterpriseIdentityContext.require().userId();
        if (request.getUid()!=null && !Objects.equals(request.getUid(),userId)) throw access.forbidden();
        UserEntity user=users.findByIdForUpdate(userId).orElseThrow(access::forbidden);
        if (!passwords.matches(request.getPwd(),user.getPasswordHash())) throw access.forbidden();
        passwordPolicy.validate(request.getNewPwd());
        if (passwords.matches(request.getNewPwd(),user.getPasswordHash())) throw new IllegalArgumentException("新密码不能与旧密码相同");
        user.setPasswordHash(passwords.encode(request.getNewPwd())); user.setUpdatedAt(System.currentTimeMillis()); users.save(user);
        UserSecurityEntity state=securityState(userId); state.setMustChangePassword(false); TemporaryCredential.clear(state); state.setPasswordChangedAt(System.currentTimeMillis()); security.save(state);
        mfaChallenges.deleteByUserId(userId);
        sessions.revokeUser(userId);
    }

    public PageResult<UserGridVO> page(int page, int size, UserGridRequest request) {
        Long requestedOrg=request==null?null:request.getOid();
        List<UserEntity> source=visibleUsers(requestedOrg);
        String keyword=request==null?null:request.getKeyword();
        Set<Long> roleFilter=request==null||request.getRoleIdList()==null?Set.of():new HashSet<>(request.getRoleIdList());
        EnterpriseIdentityContext.Identity actor=EnterpriseIdentityContext.require();
        Long roleScopeOrg=requestedOrg!=null?requestedOrg:(actor.systemAdmin()?null:actor.organizationId());
        List<UserGridVO> values=source.stream()
                .filter(u->StringUtils.isBlank(keyword)||StringUtils.containsIgnoreCase(u.getName(),keyword)||StringUtils.containsIgnoreCase(u.getAccount(),keyword))
                .filter(u->request==null||request.getStatusList()==null||request.getStatusList().isEmpty()||request.getStatusList().contains(u.isEnabled()))
                .filter(u->request==null||request.getOriginList()==null||request.getOriginList().isEmpty()||request.getOriginList().contains(u.getOrigin()))
                .filter(u->roleFilter.isEmpty()||membershipService.roleIds(u.getId(),roleScopeOrg).stream().anyMatch(roleFilter::contains))
                .map(u->grid(u,roleScopeOrg)).toList();
        return slice(values,page,size);
    }

    public List<UserEntity> visibleUsers(Long requestedOrg) {
        EnterpriseIdentityContext.Identity actor=EnterpriseIdentityContext.require();
        if(actor.systemAdmin() && requestedOrg==null) return users.findAll();
        Long orgId=requestedOrg==null?actor.organizationId():requestedOrg;
        access.requireOrganizationAccess(orgId,false);
        Set<Long> orgs=new HashSet<>(); organizations.findAll().stream().filter(o->access.isDescendantOrSelf(o.getId(),orgId)).forEach(o->orgs.add(o.getId()));
        return users.findAll().stream()
                .filter(u->orgMembers.findByUserId(u.getId()).stream().anyMatch(m->orgs.contains(m.getOrganizationId())))
                .distinct().toList();
    }

    /** Minimal policy identity; not an administrative user-directory lookup. */
    public UserFormVO policyForm(Long userId) {
        var subject=io.dataease.enterprise.security.DataPolicySubject.resolve(userId);
        UserEntity user=access.requireUser(subject.userId());
        if(!user.isEnabled()||user.isLocked())throw access.forbidden();
        Long org=subject.organizationId();
        UserFormVO vo=new UserFormVO();
        vo.setId(user.getId());
        vo.setDefaultOid(org);
        vo.setAccount(user.getAccount());
        vo.setName(user.getName());
        vo.setEmail(user.getEmail());
        vo.setPhone(user.getPhone());
        vo.setOrgName(access.requireOrganization(org).getName());
        vo.setRoleIds(membershipService.roleIds(user.getId(),org).stream().map(String::valueOf).toList());
        vo.setEffectiveVariables(sysVariables.effectiveBindings(user.getId(),org));
        return vo;
    }

    public UserFormVO form(Long userId) {
        UserEntity user=access.requireUser(userId);
        EnterpriseIdentityContext.Identity actor=EnterpriseIdentityContext.get();
        V3BaseUser scoped=V3UserUtil.getUser(userId);
        Long effectiveOrg=scoped!=null&&scoped.getOid()!=null?scoped.getOid():user.getDefaultOrgId();

        if(actor!=null&&!actor.systemAdmin()&&!Objects.equals(actor.userId(),userId)){
            access.requireOrganizationAccess(effectiveOrg,false);
        }else if(actor==null&&scoped==null){
            throw access.forbidden();
        }

        UserFormVO vo=new UserFormVO(); vo.setId(user.getId()); vo.setDefaultOid(effectiveOrg);
        vo.setOrgName(organizations.findById(effectiveOrg).map(OrganizationEntity::getName).orElse(""));
        vo.setAccount(user.getAccount()); vo.setName(user.getName()); vo.setEmail(user.getEmail()); vo.setPhonePrefix(user.getPhonePrefix());
        vo.setPhone(user.getPhone()); vo.setEnable(user.isEnabled()); vo.setOrigin(user.getOrigin()); vo.setModel("enterprise");
        vo.setRoleIds(membershipService.roleIds(user.getId(),effectiveOrg).stream().map(String::valueOf).toList());
        vo.setMfaEnable(securityState(user.getId()).isMfaEnabled()); vo.setVariables(sysVariables.userBindings(user.getId()));
        if(scoped!=null&&Objects.equals(scoped.getId(),userId))
            vo.setEffectiveVariables(sysVariables.effectiveBindings(user.getId(),effectiveOrg));
        return vo;
    }

    public UserGridVO grid(UserEntity user) {
        return grid(user,user.getDefaultOrgId());
    }

    public UserGridVO grid(UserEntity user,Long organizationId) {
        Long scope=organizationId;
        if(scope==null){
            EnterpriseIdentityContext.Identity actor=EnterpriseIdentityContext.get();
            scope=actor==null?user.getDefaultOrgId():actor.organizationId();
        }
        if(scope!=null&&!orgMembers.existsByUserIdAndOrganizationId(user.getId(),scope)){
            scope=user.getDefaultOrgId();
        }
        UserGridVO vo=new UserGridVO(); vo.setId(user.getId()); vo.setAccount(user.getAccount()); vo.setName(user.getName());
        vo.setEmail(user.getEmail()); vo.setPhonePrefix(user.getPhonePrefix()); vo.setPhone(user.getPhone()); vo.setEnable(user.isEnabled());
        vo.setCreateTime(user.getCreatedAt()); vo.setOrigin(user.getOrigin()); vo.setLocked(user.isLocked());
        Long effectiveScope=scope;
        vo.setRoleItems(membershipService.rolesFor(user.getId(),effectiveScope).stream().map(r->{UserGridRoleItem item=new UserGridRoleItem();item.setId(r.getId());item.setName(r.getName());return item;}).toList());
        organizations.findById(effectiveScope).ifPresent(o->{UserOrgItem item=new UserOrgItem();item.setId(o.getId());item.setName(o.getName());vo.setOrgItem(item);});
        return vo;
    }

    public CurUserVO current() {
        EnterpriseIdentityContext.Identity actor=EnterpriseIdentityContext.require(); UserEntity user=access.requireUser(actor.userId());
        CurUserVO vo=new CurUserVO(); vo.setId(user.getId()); vo.setName(user.getName()); vo.setOid(actor.organizationId()); vo.setLanguage(user.getLanguage());
        vo.setSystemAdmin(actor.systemAdmin()); vo.setOrgAdmin(actor.organizationAdmin()); return vo;
    }

    public CurUserVO byAccount(String account) {
        UserEntity user=users.findByAccountIgnoreCase(account).orElseThrow(()->new IllegalArgumentException("用户不存在"));
        CurUserVO vo=new CurUserVO(); vo.setId(user.getId()); vo.setName(user.getName()); vo.setOid(user.getDefaultOrgId()); vo.setLanguage(user.getLanguage());
        vo.setSystemAdmin(access.isSystemAdmin(user.getId())); vo.setOrgAdmin(access.isOrganizationAdmin(user.getId(), user.getDefaultOrgId())); return vo;
    }

    public List<UserOptionVO> options(Long orgId) {
        return visibleUsers(orgId).stream().map(u->{UserOptionVO vo=new UserOptionVO();vo.setId(u.getId());vo.setName(u.getName());vo.setAccount(u.getAccount());return vo;}).toList();
    }

    public PageResult<UserItemVO> usersForRole(Long roleId,int page,int size,UserRequest request,boolean selected) {
        RoleEntity role=access.requireRole(roleId); Long orgId=role.getOrganizationId()==null?EnterpriseIdentityContext.require().organizationId():role.getOrganizationId();
        Set<Long> selectedIds=new HashSet<>(memberships.findByRoleId(roleId).stream().map(MembershipEntity::getUserId).toList());
        String keyword=request==null?null:request.getKeyword();
        List<UserItemVO> values=visibleUsers(orgId).stream().filter(u->selected==selectedIds.contains(u.getId()))
                .filter(u->StringUtils.isBlank(keyword)||StringUtils.containsIgnoreCase(u.getName(),keyword)||StringUtils.containsIgnoreCase(u.getAccount(),keyword))
                .map(u->{UserItemVO vo=new UserItemVO();vo.setId(u.getId());vo.setAccount(u.getAccount());vo.setName(u.getName());vo.setEmail(u.getEmail());vo.setEnable(u.isEnabled());return vo;}).toList();
        return slice(values,page,size);
    }

    public UserSecurityEntity securityState(Long userId) {
        return security.findById(userId).orElseGet(()->{UserSecurityEntity s=new UserSecurityEntity();s.setUserId(userId);s.setMustChangePassword(false);return security.save(s);});
    }
    @Transactional
    public void switchLanguage(String lang) {
        UserEntity u=users.findByIdForUpdate(EnterpriseIdentityContext.require().userId()).orElseThrow(access::forbidden);
        u.setLanguage(StringUtils.defaultIfBlank(lang,"zh-CN"));u.setUpdatedAt(System.currentTimeMillis());users.save(u);
    }

    private void requireManage(UserEntity user) {
        EnterpriseIdentityContext.Identity actor=EnterpriseIdentityContext.require();
        if(actor.systemAdmin())return; access.requireOrganizationAccess(user.getDefaultOrgId(),true);
        if(access.isSystemAdmin(user.getId()))throw access.forbidden();
        // Account-wide mutations (password, disable, delete, identity fields) affect all
        // organizations; an organization administrator must control every membership.
        for (OrgMemberEntity member : orgMembers.findByUserId(user.getId())) {
            access.requireOrganizationAccess(member.getOrganizationId(), true);
        }
    }
    private void protectAdmin(Long userId) {
        if(access.isSystemAdmin(userId)){
            long admins=users.findAll().stream().filter(UserEntity::isEnabled).filter(u->!u.isLocked()).filter(u->!Objects.equals(u.getId(),userId)).filter(u->access.isSystemAdmin(u.getId())).count();
            if(admins==0)throw access.forbidden();
        }
        for(MembershipEntity m:memberships.findByUserId(userId)) membershipService.protectLastAdministrator(userId,m.getOrganizationId(),m.getRoleId());
    }
    private String required(String value,String message){if(StringUtils.isBlank(value))throw new IllegalArgumentException(message);return value.trim();}
    private <T> PageResult<T> slice(List<T> values,int page,int size){int p=Math.max(1,page),s=Math.max(1,Math.min(500,size));int from=(int)Math.min((long)(p-1)*s,values.size()),to=(int)Math.min((long)from+s,values.size());return new PageResult<>(values.subList(from,to),(long)values.size(),PageRequest.of(p-1,s));}
}
