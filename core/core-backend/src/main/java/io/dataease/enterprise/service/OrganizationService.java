package io.dataease.enterprise.service;

import io.dataease.api.permissions.org.dto.*;
import io.dataease.api.permissions.org.vo.*;
import io.dataease.enterprise.domain.*;
import io.dataease.enterprise.init.MenuAuthorizationBootstrap;
import io.dataease.enterprise.repository.*;
import io.dataease.enterprise.security.*;
import io.dataease.result.PageResult;
import io.dataease.utils.IDUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

@Service
public class OrganizationService {
    @jakarta.annotation.Resource
    private io.dataease.enterprise.security.DataPolicyRevision dataPolicyRevision;
    private final OrganizationRepository organizations;
    private final MembershipRepository memberships;
    private final OrgMemberRepository orgMembers;
    private final RoleRepository roles;
    private final UserRepository users;
    private final EnterpriseAccessService access;
    private final MembershipService membershipService;
    private final ResourceGrantRepository resourceGrants;
    private final RowPolicyRepository rowPolicies;
    private final ColumnPolicyRepository columnPolicies;
    private final MenuAuthorizationBootstrap menuAuthorization;
    private final ResourceRepository resources;
    private final EnterpriseJwtService sessions;

    public OrganizationService(OrganizationRepository organizations, MembershipRepository memberships,
                               OrgMemberRepository orgMembers, RoleRepository roles, UserRepository users,
                               EnterpriseAccessService access, MembershipService membershipService,
                               ResourceGrantRepository resourceGrants, RowPolicyRepository rowPolicies,
                               ColumnPolicyRepository columnPolicies, MenuAuthorizationBootstrap menuAuthorization, ResourceRepository resources, EnterpriseJwtService sessions) {
        this.organizations = organizations; this.memberships = memberships; this.orgMembers = orgMembers;
        this.roles = roles; this.users = users;
        this.access = access; this.membershipService = membershipService;
        this.resourceGrants=resourceGrants; this.rowPolicies=rowPolicies; this.columnPolicies=columnPolicies; this.menuAuthorization=menuAuthorization; this.resources=resources; this.sessions=sessions;
    }

    public List<OrgPageVO> tree() {
        List<OrganizationEntity> visible = scopedOrganizations();
        Map<Long, OrgPageVO> mapped = visible.stream().collect(Collectors.toMap(OrganizationEntity::getId, this::toPage));
        List<OrgPageVO> roots = new ArrayList<>();
        visible.forEach(org -> {
            OrgPageVO node = mapped.get(org.getId());
            OrgPageVO parent = org.getParentId() == null ? null : mapped.get(org.getParentId());
            if (parent == null) roots.add(node);
            else {
                if (parent.getChildren() == null) parent.setChildren(new ArrayList<>());
                parent.getChildren().add(node);
            }
        });
        return roots;
    }

    public List<OrganizationEntity> children(Long parentId) {
        return scopedOrganizations().stream().filter(o -> Objects.equals(o.getParentId(), parentId))
                .sorted(Comparator.comparingInt(OrganizationEntity::getSortOrder).thenComparing(OrganizationEntity::getName)).toList();
    }

    @Transactional
    public Long create(OrgCreator request) {
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        Long parentId = request == null ? null : request.getPid();
        if (parentId == null || parentId == 0L) parentId = EnterpriseIdentityContext.require().organizationId();
        access.requireOrganizationAccess(parentId, true);
        // Creation and deletion share the policy lock; verify the parent even for system admins.
        access.requireOrganization(parentId);
        String name = requireName(request == null ? null : request.getName());
        if (organizations.findByNameAndParentId(name, parentId).isPresent()) throw new IllegalArgumentException("同级组织名称已存在");
        OrganizationEntity org = new OrganizationEntity();
        org.setId(IDUtils.snowID());
        org.setName(name);
        org.setParentId(parentId);
        org.setSortOrder(children(parentId).size() + 1);
        org.setCreatedAt(System.currentTimeMillis());
        org.setUpdatedAt(org.getCreatedAt());
        organizations.save(org);
        membershipService.ensureBuiltInRoles(org.getId());
        menuAuthorization.initializeOrganization(org.getId());
        if (request.getAdminIds() != null) {
            Long adminRoleId = membershipService.orgAdminRole(org.getId()).getId();
            for (Long userId : request.getAdminIds()) {
                requireCandidate(userId);
                membershipService.ensureMembership(userId, org.getId(), adminRoleId);
            }
        }
        return org.getId();
    }

    @Transactional
    public void edit(OrgEditor request) {
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        if (request == null || request.getId() == null) throw new IllegalArgumentException("组织ID不能为空");
        access.requireOrganizationAccess(request.getId(), true);
        OrganizationEntity org = access.requireOrganization(request.getId());
        org.setName(requireName(request.getName()));
        org.setUpdatedAt(System.currentTimeMillis());
        organizations.save(org);
    }

    @Transactional
    public void delete(Long id) {
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        if (id == null || Objects.equals(id, EnterpriseConstants.ROOT_ORGANIZATION_ID)) throw access.forbidden();
        access.requireOrganizationAccess(id, true);
        if (!organizations.findByParentIdOrderBySortOrderAscNameAsc(id).isEmpty()) throw new IllegalStateException("请先删除子组织");
        if (!orgMembers.findByOrganizationId(id).isEmpty()) throw new IllegalStateException("请先移出组织成员");
        if (!memberships.findByOrganizationId(id).isEmpty()) throw new IllegalStateException("组织仍存在角色分配");
        if (resources.existsByOrganizationId(id)) throw new IllegalStateException("组织仍存在业务资源，请先处理资源");
        for(RoleEntity role:roles.findByOrganizationIdOrderByBuiltInDescNameAsc(id)){
            resourceGrants.deleteBySubjectTypeAndSubjectId("ROLE",role.getId());
            rowPolicies.deleteBySubjectTypeAndSubjectId("role",role.getId());
            columnPolicies.deleteBySubjectTypeAndSubjectId("role",role.getId());
            roles.delete(role);
        }
        resourceGrants.deleteByOrganizationId(id);
        rowPolicies.deleteBySubjectTypeAndSubjectId("dept",id);
        columnPolicies.deleteBySubjectTypeAndSubjectId("dept",id);
        organizations.deleteById(id);
    }

    public List<MountedVO> mounted(String keyword) {
        List<OrganizationEntity> visible = scopedOrganizations();
        Set<Long> ids = visible.stream().map(OrganizationEntity::getId).collect(Collectors.toSet());
        Map<Long, List<OrganizationEntity>> children = new HashMap<>();
        for (OrganizationEntity org : visible) {
            Long parent = ids.contains(org.getParentId()) ? org.getParentId() : null;
            children.computeIfAbsent(parent, ignored -> new ArrayList<>()).add(org);
        }
        return mountedChildren(null, keyword, children, new HashSet<>());
    }

    public List<Long> logScope() {
        EnterpriseIdentityContext.Identity actor = EnterpriseIdentityContext.require();
        return actor.systemAdmin() ? null : scopedOrganizations().stream().map(OrganizationEntity::getId).toList();
    }

    public OrgDetailVO detail(Long id) {
        access.requireOrganizationAccess(id, false);
        OrganizationEntity org = access.requireOrganization(id);
        return new OrgDetailVO(org.getId(), org.getName(), org.getParentId(), rootPath(id));
    }

    public List<String> subOrganizations() {
        return scopedOrganizations().stream().map(o -> String.valueOf(o.getId())).toList();
    }

    public PageResult<SysOrgMemberVO> memberPage(SysOrgMemberRequest request) {
        Long orgId = request == null ? null : request.getOrgId();
        access.requireOrganizationAccess(orgId, false);
        String keyword = request == null ? null : request.getKeyword();
        Map<Long, UserEntity> unique = new LinkedHashMap<>();
        orgMembers.findByOrganizationId(orgId).stream().map(OrgMemberEntity::getUserId)
                .map(users::findById).flatMap(Optional::stream)
                .filter(u -> StringUtils.isBlank(keyword) || StringUtils.containsIgnoreCase(u.getName(), keyword)
                        || StringUtils.containsIgnoreCase(u.getAccount(), keyword))
                .forEach(u -> unique.putIfAbsent(u.getId(), u));
        List<SysOrgMemberVO> values = unique.values().stream().map(u -> member(u, orgId)).toList();
        int page = request == null || request.getCurrentPage() == null ? 1 : request.getCurrentPage().intValue();
        int size = request == null || request.getPageSize() == null ? 10 : request.getPageSize().intValue();
        return page(values, page, size);
    }

    public List<SysOrgMemberVO> memberCandidates(String keyword) {
        EnterpriseIdentityContext.Identity actor = EnterpriseIdentityContext.require();
        if (!actor.systemAdmin() && !actor.organizationAdmin()) throw access.forbidden();
        Long orgId = actor.organizationId();
        Set<Long> memberIds = orgMembers.findByOrganizationId(orgId).stream()
                .map(OrgMemberEntity::getUserId).collect(Collectors.toSet());
        return users.findAll().stream()
                .filter(UserEntity::isEnabled)
                .filter(u -> !access.isSystemAdmin(u.getId()) || actor.systemAdmin())
                .filter(u -> !memberIds.contains(u.getId()))
                .filter(u -> actor.systemAdmin() || orgMembers.findByUserId(u.getId()).stream()
                        .anyMatch(m -> access.isDescendantOrSelf(m.getOrganizationId(),orgId)))
                .filter(u -> StringUtils.isBlank(keyword) || StringUtils.containsIgnoreCase(u.getName(), keyword)
                        || StringUtils.containsIgnoreCase(u.getAccount(), keyword))
                .map(u -> member(u, null)).toList();
    }

    @Transactional
    public void addMembers(SysOrgMemberAddRequest request) {
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        access.requireOrganizationAccess(request.getOrgId(), true);
        Collection<Long> roleIds = request.getRoleIds() == null || request.getRoleIds().isEmpty()
                ? List.of(membershipService.defaultRole(request.getOrgId()).getId()) : request.getRoleIds();
        for (Long userId : request.getUserIds() == null ? List.<Long>of() : request.getUserIds()) {
            requireCandidate(userId);
            membershipService.assign(userId, request.getOrgId(), roleIds);
        }
    }

    @Transactional
    public void removeMember(Long userId, Long orgId) {
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        access.requireOrganizationAccess(orgId, true);
        UserEntity user=access.requireUser(userId);
        if(!EnterpriseIdentityContext.require().systemAdmin()&&access.isSystemAdmin(userId))throw access.forbidden();
        if(Objects.equals(user.getDefaultOrgId(),orgId))
            throw new IllegalStateException("请先修改用户默认组织");
        if(resources.findByOwnerId(userId).stream().anyMatch(resource->Objects.equals(resource.getOrganizationId(),orgId)))
            throw new IllegalStateException("请先处理用户在该组织中的业务资源");
        membershipService.removeUserFromOrg(userId, orgId);
        resourceGrants.deleteBySubjectTypeAndSubjectIdAndOrganizationId("USER",userId,orgId);
        sessions.revokeOrganization(userId,orgId);
    }

    @Transactional
    public void switchMemberRole(SysOrgMemberRoleSwitchRequest request) {
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        access.requireOrganizationAccess(request.getOrgId(), true);
        if(!EnterpriseIdentityContext.require().systemAdmin()&&access.isSystemAdmin(request.getUserId()))throw access.forbidden();
        if(!access.hasOrganization(request.getUserId(),request.getOrgId()))throw access.forbidden();
        membershipService.replace(request.getUserId(), request.getOrgId(), request.getRoleIds());
        sessions.revokeOrganization(request.getUserId(),request.getOrgId());
    }

    private void requireCandidate(Long userId) {
        var actor=EnterpriseIdentityContext.require();
        var user=access.requireUser(userId);
        if(!user.isEnabled())throw access.forbidden();
        if(actor.systemAdmin())return;
        if(access.isSystemAdmin(userId)||orgMembers.findByUserId(userId).stream()
                .noneMatch(member->access.isDescendantOrSelf(member.getOrganizationId(),actor.organizationId())))
            throw access.forbidden();
    }

    public List<SysOrgRoleOptionVO> roleOptions(Long orgId) {
        access.requireOrganizationAccess(orgId, false);
        return roles.findByOrganizationIdOrderByBuiltInDescNameAsc(orgId).stream().map(role -> {
            SysOrgRoleOptionVO item = new SysOrgRoleOptionVO();
            item.setId(role.getId()); item.setName(role.getName()); return item;
        }).toList();
    }

    public List<OrganizationEntity> scopedOrganizations() {
        EnterpriseIdentityContext.Identity actor = EnterpriseIdentityContext.require();
        return organizations.findAll().stream()
                .filter(o -> actor.systemAdmin() || access.isDescendantOrSelf(o.getId(), actor.organizationId()))
                .sorted(Comparator.comparingInt(OrganizationEntity::getSortOrder).thenComparing(OrganizationEntity::getName))
                .toList();
    }

    private OrgPageVO toPage(OrganizationEntity org) {
        OrgPageVO vo = new OrgPageVO(); vo.setId(org.getId()); vo.setName(org.getName());
        vo.setCreateTime(org.getCreatedAt()); vo.setReadOnly(false); vo.setChildren(new ArrayList<>()); return vo;
    }
    private List<MountedVO> mountedChildren(Long parentId, String keyword,
                                            Map<Long, List<OrganizationEntity>> children, Set<Long> path) {
        List<MountedVO> result = new ArrayList<>();
        for (OrganizationEntity org : children.getOrDefault(parentId, List.of())) {
            if (!path.add(org.getId())) continue;
            List<MountedVO> descendants = mountedChildren(org.getId(), keyword, children, path);
            path.remove(org.getId());
            if (StringUtils.isNotBlank(keyword) && !StringUtils.containsIgnoreCase(org.getName(), keyword)
                    && descendants.isEmpty()) continue;
            MountedVO vo = new MountedVO();
            vo.setId(org.getId()); vo.setName(org.getName()); vo.setReadOnly(false);
            vo.setChildren(descendants); vo.setLeaf(descendants.isEmpty());
            result.add(vo);
        }
        return result;
    }
    private SysOrgMemberVO member(UserEntity user, Long orgId) {
        SysOrgMemberVO vo = new SysOrgMemberVO(); vo.setId(user.getId()); vo.setAccount(user.getAccount());
        vo.setName(user.getName()); vo.setEmail(user.getEmail()); vo.setEnable(user.isEnabled());
        if (orgId != null) vo.setRoles(membershipService.rolesFor(user.getId(), orgId).stream().map(r -> {
            SysOrgMemberVO.RoleItem item = new SysOrgMemberVO.RoleItem(); item.setRoleId(r.getId()); item.setRoleName(r.getName()); return item;
        }).toList());
        return vo;
    }
    private String rootPath(Long id) {
        ArrayDeque<String> parts = new ArrayDeque<>(); Set<Long> seen = new HashSet<>(); Long current = id;
        while (current != null && seen.add(current)) { OrganizationEntity org = access.requireOrganization(current); parts.addFirst(String.valueOf(org.getId())); current = org.getParentId(); }
        return String.join("/", parts);
    }
    private String requireName(String name) { if (StringUtils.isBlank(name)) throw new IllegalArgumentException("组织名称不能为空"); return name.trim(); }
    private <T> PageResult<T> page(List<T> values, int page, int size) {
        int p=Math.max(1,page), s=Math.max(1,Math.min(500,size)); int from=(int)Math.min((long)(p-1)*s,values.size()),to=(int)Math.min((long)from+s,values.size());
        return new PageResult<>(values.subList(from,to),(long)values.size(),PageRequest.of(p-1,s));
    }
}
