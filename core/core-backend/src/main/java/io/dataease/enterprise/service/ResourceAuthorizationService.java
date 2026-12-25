package io.dataease.enterprise.service;

import io.dataease.api.permissions.auth.dto.*;
import io.dataease.api.permissions.auth.vo.*;
import io.dataease.api.permissions.user.vo.UserReciVO;
import io.dataease.constant.*;
import io.dataease.enterprise.domain.*;
import io.dataease.enterprise.repository.*;
import io.dataease.enterprise.security.*;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import io.dataease.enterprise.init.EnterpriseMenuBootstrap;
import io.dataease.i18n.Translator;
import io.dataease.menu.dao.auto.entity.CoreMenu;
import io.dataease.menu.dao.auto.mapper.CoreMenuRepository;
import io.dataease.utils.IDUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
public class ResourceAuthorizationService {
    @jakarta.annotation.Resource
    private io.dataease.enterprise.security.DataPolicyRevision dataPolicyRevision;
    @jakarta.annotation.Resource
    private CoreMenuRepository coreMenuRepository;
    @jakarta.annotation.Resource
    private MembershipRepository roleAssignments;
    @jakarta.annotation.Resource
    private OrgMemberRepository orgMembers;
    @jakarta.annotation.Resource
    private RowPolicyRepository rowPolicies;
    @jakarta.annotation.Resource
    private ColumnPolicyRepository columnPolicies;
    private final ResourceRepository resources;
    private final ResourceGrantRepository grants;
    private final UserRepository users;
    private final RoleRepository roles;
    private final MembershipService memberships;
    private final EnterpriseAccessService access;

    public ResourceAuthorizationService(ResourceRepository resources, ResourceGrantRepository grants,
                                        UserRepository users, RoleRepository roles,
                                        MembershipService memberships, EnterpriseAccessService access) {
        this.resources=resources; this.grants=grants; this.users=users; this.roles=roles;
        this.memberships=memberships; this.access=access;
    }

    /** Only a verified login identity may use the authenticated resource permission path. */
    private EnterpriseIdentityContext.Identity currentActor() {
        return EnterpriseIdentityContext.verifiedActor();
    }

    public boolean check(BusiPerCheckDTO request) {
        var actor = currentActor();
        return actor != null && checkFor(actor, request);
    }

    private EnterpriseIdentityContext.Identity resolveSubject(Long userId, Long organizationId) {
        if (userId == null || organizationId == null) return null;
        UserEntity subject = users.findById(userId).orElse(null);
        if (subject == null || !subject.isEnabled() || subject.isLocked()) return null;
        boolean administrator = access.isSystemAdmin(userId);
        if (!administrator && !access.hasOrganization(userId, organizationId)) return null;
        return new EnterpriseIdentityContext.Identity(userId, organizationId, administrator,
                access.isOrganizationAdmin(userId, organizationId), null, true);
    }

    public boolean checkFor(Long userId, Long organizationId, BusiPerCheckDTO request) {
        var actor=resolveSubject(userId,organizationId);
        return actor!=null&&checkFor(actor,request);
    }

    public PermissionValVO permissionFor(Long userId, Long organizationId, Long resourceId, BusiResourceEnum type) {
        return permissionValue(resolveSubject(userId,organizationId),type,resourceId);
    }

    /** Use the authenticated identity already verified by the request filter. */
    public PermissionValVO currentPermission(BusiResourceEnum type, Long resourceId) {
        return permissionValue(currentActor(), type, resourceId);
    }

    private PermissionValVO permissionValue(EnterpriseIdentityContext.Identity actor,BusiResourceEnum type,Long resourceId) {
        return permissionValue(effectivePermissions(actor,type,resourceId,EnumSet.allOf(AuthEnum.class)));
    }

    private PermissionValVO permissionValue(EnumSet<AuthEnum> allowed) {
        int weight=0;
        for(AuthEnum permission:List.of(AuthEnum.AUTH,AuthEnum.MANAGE,AuthEnum.USER,AuthEnum.READ)){
            if(allowed.contains(permission)){weight=permission.getWeight();break;}
        }
        int ext=(allowed.contains(AuthEnum.EXPORT)?1:0)+(allowed.contains(AuthEnum.EXPORT_VIEW)?10:0)
                +(allowed.contains(AuthEnum.EXPORT_DETAIL)?100:0);
        return new PermissionValVO(weight,ext);
    }

    private boolean checkFor(EnterpriseIdentityContext.Identity actor, BusiPerCheckDTO request) {
        if(request==null||request.getAuthEnum()==null)return false;
        return effectivePermissions(actor,request.getBusiEnum(),request.getId(),EnumSet.of(request.getAuthEnum()))
                .contains(request.getAuthEnum());
    }

    /** Compute the requested grants in one traversal; no cross-request authorization cache. */
    private EnumSet<AuthEnum> effectivePermissions(EnterpriseIdentityContext.Identity actor,BusiResourceEnum kind,
                                                    Long id,EnumSet<AuthEnum> wanted){
        return effectivePermissions(actor, kind, id, wanted, null);
    }

    // Each menu response owns its own read cache. Never reuse grants across sessions or requests.
    private final class MenuReadCache {
        private final Map<Long, Optional<ResourceEntity>> catalog = new HashMap<>();
        private final Map<Long, List<ResourceGrantEntity>> byResource = new HashMap<>();
        private Set<Long> roleIds;

        ResourceEntity resource(Long id) {
            return catalog.computeIfAbsent(id, key -> resources.findByResourceTypeAndResourceId("menu", key)).orElse(null);
        }

        List<ResourceGrantEntity> grantsFor(Long id) {
            return byResource.computeIfAbsent(id, key -> grants.findByResourceTypeAndResourceId("menu", key));
        }

        Set<Long> rolesFor(EnterpriseIdentityContext.Identity actor) {
            if (roleIds == null) roleIds = new HashSet<>(memberships.roleIds(actor.userId(), actor.organizationId()));
            return roleIds;
        }
    }

    public Set<Long> currentReadableMenus(Collection<Long> ids) {
        var actor = currentActor();
        if (actor == null || ids == null || ids.isEmpty()) return Set.of();
        var cache = new MenuReadCache();
        Set<Long> allowed = new HashSet<>();
        for (Long id : ids) {
            if (effectivePermissions(actor, BusiResourceEnum.MENU, id, EnumSet.of(AuthEnum.READ), cache)
                    .contains(AuthEnum.READ)) allowed.add(id);
        }
        return allowed;
    }

    private EnumSet<AuthEnum> effectivePermissions(EnterpriseIdentityContext.Identity actor,BusiResourceEnum kind,
                                                    Long id,EnumSet<AuthEnum> wanted,MenuReadCache cache){
        var result=EnumSet.noneOf(AuthEnum.class);
        if(actor==null||id==null||id<=0||kind==null||kind==BusiResourceEnum.DATA_FILLING||isRetiredMenu(type(kind),id))return result;
        if(actor.systemAdmin()) {
            boolean exists = kind == BusiResourceEnum.MENU
                    ? (coreMenuRepository != null && coreMenuRepository.existsById(id))
                    : (wanted.equals(EnumSet.of(AuthEnum.READ)) && Objects.equals(actor,currentActor())
                        ? ChartBatchContext.resourceMetadata(type(kind),id,()->resources.findByResourceTypeAndResourceId(type(kind),id))
                        : resources.findByResourceTypeAndResourceId(type(kind),id)).isPresent();
            return exists ? EnumSet.copyOf(wanted) : result;
        }
        String key=type(kind);
        // Sending business data to a group is reserved for administrators, never a transferable menu grant.
        if (kind == BusiResourceEnum.MENU && id == EnterpriseMenuBootstrap.METRIC_ALERT) {
            if (actor.organizationAdmin() && wanted.contains(AuthEnum.READ)) result.add(AuthEnum.READ);
            return result;
        }
        // System settings are not ordinary delegable business capabilities.
        if (kind == BusiResourceEnum.MENU && systemOnlyMenu(id)) return result;
        if (kind == BusiResourceEnum.MENU && Objects.equals(id,EnterpriseMenuBootstrap.ROOT)) {
            wanted = EnumSet.copyOf(wanted);
            wanted.retainAll(EnumSet.of(AuthEnum.READ));
            if (wanted.isEmpty()) return result;
        }
        if (actor.organizationAdmin() && kind == BusiResourceEnum.MENU) {
            for (AuthEnum permission : wanted) {
                if (organizationAdminMenu(id, permission)) result.add(permission);
            }
            if (result.containsAll(wanted)) return result;
        }
        if (cache != null && kind == BusiResourceEnum.MENU) {
            return evaluateResource(actor, kind, id, wanted, result,
                    cache::resource, cache::grantsFor, () -> cache.rolesFor(actor));
        }
        boolean readOnly = wanted.equals(EnumSet.of(AuthEnum.READ));
        return evaluateResource(actor, kind, id, wanted, result,
                resourceId -> (readOnly && Objects.equals(actor,currentActor())
                        ? ChartBatchContext.resourceMetadata(key,resourceId,()->resources.findByResourceTypeAndResourceId(key,resourceId))
                        : resources.findByResourceTypeAndResourceId(key,resourceId)).orElse(null),
                resourceId -> readOnly && Objects.equals(actor,currentActor())
                        ? ChartBatchContext.resourceGrants(key,resourceId,()->grants.findByResourceTypeAndResourceId(key,resourceId))
                        : grants.findByResourceTypeAndResourceId(key,resourceId),
                () -> readOnly ?
                        io.dataease.enterprise.security.ChartBatchContext.readRoleIds(actor,
                                () -> new HashSet<>(memberships.roleIds(actor.userId(), actor.organizationId()))) :
                        new HashSet<>(memberships.roleIds(actor.userId(), actor.organizationId())));
    }

    /** Shared evaluator for individual checks and request-local batch checks. */
    private EnumSet<AuthEnum> evaluateResource(EnterpriseIdentityContext.Identity actor, BusiResourceEnum kind,
            Long id, EnumSet<AuthEnum> wanted, EnumSet<AuthEnum> result,
            java.util.function.Function<Long, ResourceEntity> findResource,
            java.util.function.Function<Long, List<ResourceGrantEntity>> findGrants,
            java.util.function.Supplier<Set<Long>> findRoles) {
        String key = type(kind);
        ResourceEntity resource = findResource.apply(id);
        if(resource==null||!inOrganization(resource,actor.organizationId()))return result;
        // Built-in organization administrators have implicit business access,
        // not a grant that can be revoked by the ordinary ACL editor.
        if (actor.organizationAdmin() && EnumSet.of(BusiResourceEnum.PANEL, BusiResourceEnum.SCREEN,
                BusiResourceEnum.DATASET, BusiResourceEnum.DATASOURCE).contains(kind)) {
            return EnumSet.copyOf(wanted);
        }
        if(Objects.equals(resource.getOwnerId(),actor.userId()))return EnumSet.copyOf(wanted);
        Set<Long> roleIds = findRoles.get();
        Set<Long> visited=new HashSet<>();
        ResourceEntity candidate=resource;
        while(candidate!=null&&inOrganization(candidate,actor.organizationId())&&visited.add(candidate.getResourceId())){
            if(isRetiredMenu(key,candidate.getResourceId()))break;
            for(var grant:findGrants.apply(candidate.getResourceId())){
                if(!Objects.equals(grant.getOrganizationId(),actor.organizationId())
                        &&!("menu".equals(key)&&grant.getOrganizationId()==null))continue;
                if(!("USER".equals(grant.getSubjectType())&&Objects.equals(grant.getSubjectId(),actor.userId())
                        ||"ROLE".equals(grant.getSubjectType())&&roleIds.contains(grant.getSubjectId())))continue;
                for(AuthEnum permission:wanted)if(covers(grant,permission))result.add(permission);
            }
            if(result.containsAll(wanted))break;
            Long parent=candidate.getParentResourceId();
            candidate=parent==null?null:findResource.apply(parent);
        }
        return result;
    }

    /**
     * Compute permissions in bulk for business rows already retrieved by a trusted caller.
     * Load only the active organization's catalog and grants; never retain this snapshot
     * across requests. The evaluator is identical to the single-resource check.
     */
    public Map<Long, PermissionValVO> currentBusinessPermissions(BusiResourceEnum kind, Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) return Map.of();
        return businessPermissions(currentActor(), kind, ids);
    }

    /** Workspace authorization before querying the business tables. No unregistered rows for non-system users. */
    public Map<Long, PermissionValVO> currentCatalogPermissions(BusiResourceEnum kind) {
        var actor = currentActor();
        if (actor == null || actor.systemAdmin()) return Map.of();
        return businessPermissions(actor, kind, null);
    }

    private Map<Long, PermissionValVO> businessPermissions(EnterpriseIdentityContext.Identity actor,
            BusiResourceEnum kind, Collection<Long> ids) {
        if (actor == null || kind == null || (kind == BusiResourceEnum.MENU || kind == BusiResourceEnum.DATA_FILLING)) return Map.of();
        Map<Long, PermissionValVO> result = new LinkedHashMap<>();
        if (actor.systemAdmin()) {
            if (ids == null) return Map.of();
            Set<Long> requested = new LinkedHashSet<>();
            for (Long id : ids) if (id != null && id > 0) requested.add(id);
            Set<Long> existing = new HashSet<>();
            var ordered = new ArrayList<>(requested);
            for (int i = 0; i < ordered.size(); i += 500) {
                resources.findByResourceTypeAndResourceIdIn(type(kind),
                        ordered.subList(i, Math.min(i + 500, ordered.size())))
                        .forEach(resource -> existing.add(resource.getResourceId()));
            }
            for (Long id : requested) result.put(id, permissionValue(existing.contains(id)
                    ? EnumSet.allOf(AuthEnum.class) : EnumSet.noneOf(AuthEnum.class)));
            return result;
        }
        String key = type(kind);
        Map<Long, ResourceEntity> catalog = new HashMap<>();
        for (var resource : resources.findByResourceTypeAndOrganizationId(key, actor.organizationId())) {
            if (inOrganization(resource, actor.organizationId()))
                catalog.put(resource.getResourceId(), resource);
        }
        boolean implicitOrganizationAccess = actor.organizationAdmin() &&
                EnumSet.of(BusiResourceEnum.PANEL, BusiResourceEnum.SCREEN, BusiResourceEnum.DATASET,
                        BusiResourceEnum.DATASOURCE).contains(kind);
        Set<Long> roleIds = implicitOrganizationAccess ? Set.of()
                : new HashSet<>(memberships.roleIds(actor.userId(), actor.organizationId()));
        Map<Long, List<ResourceGrantEntity>> grantIndex = new HashMap<>();
        if (!implicitOrganizationAccess) {
            for (var grant : grants.findByResourceTypeAndOrganizationId(key, actor.organizationId())) {
                if (!Objects.equals(grant.getOrganizationId(), actor.organizationId())) continue;
                if (("USER".equals(grant.getSubjectType()) && Objects.equals(grant.getSubjectId(), actor.userId()))
                        || ("ROLE".equals(grant.getSubjectType()) && roleIds.contains(grant.getSubjectId()))) {
                    grantIndex.computeIfAbsent(grant.getResourceId(), ignored -> new ArrayList<>()).add(grant);
                }
            }
        }
        for (Long id : ids == null ? catalog.keySet() : ids) {
            if (id == null || id <= 0 || result.containsKey(id)) continue;
            var allowed = evaluateResource(actor, kind, id, EnumSet.allOf(AuthEnum.class),
                    EnumSet.noneOf(AuthEnum.class), catalog::get,
                    resourceId -> grantIndex.getOrDefault(resourceId, List.of()), () -> roleIds);
            result.put(id, permissionValue(allowed));
        }
        return result;
    }

    /** Only organization-local menus receive implicit access. Never inherit this
     * privilege from the system settings root into global administration. */
    private boolean organizationAdminMenu(Long id, AuthEnum permission) {
        if (id == null || EnterpriseMenuBootstrap.EXCLUDED_EXTENSION_MENUS.contains(id)) return false;
        if (id == EnterpriseMenuBootstrap.ROOT) return permission == AuthEnum.READ;
        if (Set.of(EnterpriseMenuBootstrap.ORG, EnterpriseMenuBootstrap.MEMBER,
                EnterpriseMenuBootstrap.AUTH, EnterpriseMenuBootstrap.LINEAGE, EnterpriseMenuBootstrap.AI_REPORT).contains(id)) return true;
        Set<Long> roots = Set.of(AuthResourceEnum.PANEL.getMenuId(), AuthResourceEnum.SCREEN.getMenuId(),
                AuthResourceEnum.DATASET.getMenuId(), AuthResourceEnum.DATASOURCE.getMenuId());
        Long current = id;
        Set<Long> visited = new HashSet<>();
        while (current != null && current > 0 && visited.add(current) && visited.size() <= 64) {
            if (EnterpriseMenuBootstrap.EXCLUDED_EXTENSION_MENUS.contains(current)) return false;
            if (roots.contains(current)) return true;
            if (coreMenuRepository == null) return false;
            current = coreMenuRepository.findById(current).map(CoreMenu::getPid).orElse(null);
        }
        return false;
    }

    /** The organization center is a container, not a grant to global administration. */
    private boolean systemOnlyMenu(Long id) {
        if (id == null) return true;
        Set<Long> organizationBranches = Set.of(EnterpriseMenuBootstrap.ORG,EnterpriseMenuBootstrap.MEMBER,
                EnterpriseMenuBootstrap.AUTH);
        Set<Long> global = Set.of(EnterpriseMenuBootstrap.USER,EnterpriseMenuBootstrap.VARIABLE,
                EnterpriseMenuBootstrap.PERFORMANCE, EnterpriseMenuBootstrap.METRIC_ALERT,
                AuthResourceEnum.SYS_PARAM.getMenuId(),AuthResourceEnum.AI_CONFIG.getMenuId(),
                AuthResourceEnum.AI_RECORDS.getMenuId(),AuthResourceEnum.EMBEDDED.getMenuId());
        Long current = id;
        var seen = new HashSet<Long>();
        while (current != null && current > 0 && seen.add(current) && seen.size() <= 64) {
            if (global.contains(current) || EnterpriseMenuBootstrap.EXCLUDED_EXTENSION_MENUS.contains(current)) return true;
            if (organizationBranches.contains(current)) return false;
            if (current == EnterpriseMenuBootstrap.ROOT) return !Objects.equals(id,current);
            if (coreMenuRepository == null) return false;
            current = coreMenuRepository.findById(current).map(CoreMenu::getPid).orElse(null);
        }
        return current != null && current > 0;
    }

    private boolean inOrganization(ResourceEntity resource, Long organizationId) {
        return "menu".equals(resource.getResourceType()) ||
                (organizationId!=null && Objects.equals(resource.getOrganizationId(),organizationId));
    }

    public void require(BusiPerCheckDTO request){if(!check(request))throw forbidden();}

    public void requireReferenceOrganization(BusiResourceEnum kind,Long id,Long organizationId){
        if(kind==null||kind==BusiResourceEnum.MENU||id==null||id<=0||organizationId==null)throw forbidden();
        var resource=ChartBatchContext.resourceMetadata(type(kind),id,()->resources.findByResourceTypeAndResourceId(type(kind),id))
                .orElseThrow(this::notFound);
        if(!resource.isLeaf()||!Objects.equals(resource.getOrganizationId(),organizationId))throw forbidden();
    }

    /** Names are unique within the owning organization and actual parent, not across organizations. */
    public void requireAvailableBusinessName(BusiResourceEnum kind, Long id, Long parent, String name, Boolean leaf) {
        if (kind == null || kind == BusiResourceEnum.MENU || StringUtils.isBlank(name)) throw invalid();
        var actor = EnterpriseIdentityContext.requireVerifiedActor();
        var existing = id == null ? null : resources.findByResourceTypeAndResourceId(type(kind), id).orElse(null);
        Long org = actor.organizationId();
        if (existing != null) {
            requireManage(existing);
            org = existing.getOrganizationId();
            if (parent == null) parent = existing.getParentResourceId();
        }
        checkSiblingName(kind, id, parent, name, leaf, org);
    }

    private void checkSiblingName(BusiResourceEnum kind, Long id, Long parent, String name, Boolean leaf, Long org) {
        if (org == null) throw forbidden();
        Long normalized = parent == null || parent == 0L ? null : parent;
        if (resources.findByResourceTypeAndOrganizationId(type(kind), org).stream()
                .filter(r -> !Objects.equals(r.getResourceId(), id) && inOrganization(r, org))
                .anyMatch(r -> Objects.equals(r.getParentResourceId() == null || r.getParentResourceId() == 0L
                                ? null : r.getParentResourceId(), normalized)
                        && (leaf == null || leaf == r.isLeaf())
                        && name.trim().equalsIgnoreCase(r.getName()))) {
            throw DEException.of(ErrorCategory.CONFLICT, "i18n_ds_name_exists");
        }
    }

    /** Export is a read operation; only a verified system administrator may cross organizations. */
    public void requireExportDatasetScope(Long id, Long userId, Long sessionOrganizationId) {
        if (id == null || id <= 0 || userId == null || sessionOrganizationId == null) throw forbidden();
        var resource = resources.findByResourceTypeAndResourceId(type(BusiResourceEnum.DATASET), id)
                .orElseThrow(this::notFound);
        if (!resource.isLeaf() || resource.getOrganizationId() == null
                || (!Objects.equals(resource.getOrganizationId(), sessionOrganizationId) && !access.isSystemAdmin(userId)))
            throw forbidden();
    }

    @Transactional
    public void register(BusiResourceCreator creator) {
        dataPolicyRevision.bump();
        registerLocked(creator);
    }

    /**
     * Legacy HTTP sync endpoints acknowledge already persisted metadata only.
     * Catalog identity and hierarchy must be changed by the business transaction,
     * otherwise ACL inheritance can diverge from the actual resource tree.
     */
    @Transactional(readOnly=true)
    public void registerExisting(BusiResourceCreator creator){
        if(creator==null||creator.getId()==null||StringUtils.isBlank(creator.getFlag()))throw invalid();
        String kind=type(creator.getFlag());
        if(isRetiredMenu(kind,creator.getId()))throw forbidden();
        ResourceEntity resource=resources.findByResourceTypeAndResourceId(kind,creator.getId()).orElseThrow(this::notFound);
        requireManage(resource);
        Long parent=creator.getPid()==null||creator.getPid()==0?null:creator.getPid();
        if(!Objects.equals(resource.getParentResourceId(),parent)
                ||StringUtils.isNotBlank(creator.getName())&&!Objects.equals(resource.getName(),creator.getName().trim())
                ||creator.getLeaf()!=null&&resource.isLeaf()!=creator.getLeaf())throw catalogConflict();
    }

    @Transactional(readOnly=true)
    public void confirmExistingEdit(BusiResourceEditor editor){
        if(editor==null||editor.getId()==null)throw invalid();
        ResourceEntity resource=StringUtils.isBlank(editor.getFlag())
                ?findByAnyType(editor.getId()).orElseThrow(this::notFound)
                :resources.findByResourceTypeAndResourceId(type(editor.getFlag()),editor.getId()).orElseThrow(this::notFound);
        requireManage(resource);
        if(StringUtils.isNotBlank(editor.getName())&&!Objects.equals(resource.getName(),editor.getName().trim()))
            throw catalogConflict();
        if(resource.getExtraFlag()!=editor.getExtraFlag()||resource.getExtraFlag1()!=editor.getExtraFlag1())
            throw catalogConflict();
    }

    @Transactional(readOnly=true)
    public void confirmExistingMove(BusiResourceMover mover){
        if(mover==null||mover.getId()==null)throw invalid();
        ResourceEntity resource=findByAnyType(mover.getId()).orElseThrow(this::notFound);
        requireManage(resource);
        Long parent=mover.getPid()==null||mover.getPid()==0?null:mover.getPid();
        if(!Objects.equals(resource.getParentResourceId(),parent))throw catalogConflict();
    }

    @Transactional(readOnly=true)
    public void confirmExistingDelete(Long id){
        if(id==null||id<=0)throw invalid();
        // Even an administrator cannot delete ACL metadata before the actual business resource.
        for(BusiResourceEnum kind:BusiResourceEnum.values()){
            if (kind == BusiResourceEnum.DATA_FILLING) continue;
            if(resources.findByResourceTypeAndResourceId(type(kind),id).isPresent())throw catalogConflict();
        }
    }

    private DEException catalogConflict(){
        return DEException.of(ErrorCategory.CONFLICT,"i18n_error_version_conflict");
    }

    private void registerLocked(BusiResourceCreator creator){
        if(creator==null||creator.getId()==null||StringUtils.isBlank(creator.getFlag()))throw invalid();
        String type=type(creator.getFlag());
        EnterpriseIdentityContext.Identity actor=EnterpriseIdentityContext.requireVerifiedActor();
        access.requireFreshActor(actor);
        if(isRetiredMenu(type,creator.getId()))throw forbidden();
        if("menu".equals(type)&&!actor.systemAdmin())throw forbidden();
        ResourceEntity entity=resources.findByResourceTypeAndResourceId(type,creator.getId()).orElseGet(ResourceEntity::new);
        boolean existing=entity.getId()!=null;
        if(existing)requireManage(entity);
        Long resourceOrg=existing?entity.getOrganizationId():actor.organizationId();
        if(!"menu".equals(type)&&resourceOrg==null)throw forbidden();
        Long targetParent=creator.getPid()==null||creator.getPid()==0?null:creator.getPid();
        if(targetParent!=null && targetParent>0 && (entity.getId()==null || !Objects.equals(targetParent,entity.getParentResourceId()))){
            ResourceEntity parent=resources.findByResourceTypeAndResourceId(type,targetParent).orElse(null);
            if(parent!=null){
                if(parent.isLeaf()||isDescendant(parent,creator.getId()))throw invalid();
                if(!inOrganization(parent,resourceOrg))throw forbidden();
                requireManage(parent);
            }else{
                // Virtual organization roots do not have a business resource row.
                if(!Objects.equals(targetParent,resourceOrg))throw forbidden();
                access.requireOrganizationAccess(targetParent,false);
            }
        }
        if ("datasource".equals(type) || "dataset".equals(type))
            checkSiblingName(BusiResourceEnum.valueOf(type.toUpperCase(Locale.ROOT)), creator.getId(), targetParent,
                    StringUtils.defaultIfBlank(creator.getName(), String.valueOf(creator.getId())),
                    !Boolean.FALSE.equals(creator.getLeaf()), resourceOrg);
        if(!existing){entity.setId(IDUtils.snowID());entity.setCreatedAt(System.currentTimeMillis());
            entity.setOrganizationId("menu".equals(type)?null:resourceOrg);}
        entity.setResourceType(type);entity.setResourceId(creator.getId());
        entity.setParentResourceId(creator.getPid()==null||creator.getPid()==0?null:creator.getPid());
        entity.setOwnerId(entity.getOwnerId()==null?actor.userId():entity.getOwnerId());
        entity.setName(StringUtils.defaultIfBlank(creator.getName(),String.valueOf(creator.getId())).trim());
        entity.setLeaf(!Boolean.FALSE.equals(creator.getLeaf()));entity.setExtraFlag(creator.getExtraFlag());entity.setExtraFlag1(creator.getExtraFlag1());
        entity.setUpdatedAt(System.currentTimeMillis());resources.save(entity);
    }

    /** Serialize dependency-changing writes with resource deletion and policy changes. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void lockBusinessMutation() {
        dataPolicyRevision.lockCurrent();
        access.requireFreshActor(EnterpriseIdentityContext.requireVerifiedActor());
    }

    /**
     * Called only from the business persistence layer, after endpoint authorization.
     * Never claim an existing, unregistered legacy resource for its current editor.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void recordPersisted(BusiResourceEnum kind, Long id, Long parent, String name,
                                Boolean leaf, boolean created) {
        recordPersisted(kind,id,parent,name,leaf,created,false);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void recordPersisted(BusiResourceEnum kind, Long id, Long parent, String name,
                                Boolean leaf, boolean created, boolean draftOnly) {
        recordPersisted(kind,id,parent,name,leaf,created,draftOnly,false);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void recordPersisted(BusiResourceEnum kind, Long id, Long parent, String name,
                                Boolean leaf, boolean created, boolean draftOnly, boolean localPublication) {
        EnterpriseIdentityContext.requireVerifiedActor();
        if (kind == null || kind == BusiResourceEnum.MENU || id == null || id <= 0) throw invalid();
        // Never silently commit a business row without the corresponding ACL registration.
        dataPolicyRevision.lockCurrent();
        ResourceEntity prior = resources.findByResourceTypeAndResourceId(type(kind), id).orElse(null);
        if (created == (prior != null)) throw catalogConflict();
        Long normalizedParent = parent == null ? (prior == null ? null : prior.getParentResourceId())
                : parent == 0L ? null : parent;
        boolean sameAcl = prior != null && Objects.equals(prior.getParentResourceId(), normalizedParent)
                && (leaf == null || leaf == prior.isLeaf());
        if (draftOnly && sameAcl && (kind == BusiResourceEnum.PANEL || kind == BusiResourceEnum.SCREEN)) {
            if (localPublication && prior.isLeaf()) dataPolicyRevision.bumpLocalPublicationBusiness();
            else dataPolicyRevision.bumpBusiness();
        }
        else if (sameAcl && kind == BusiResourceEnum.DATASET && prior.isLeaf())
            dataPolicyRevision.bumpDataset(id);
        else dataPolicyRevision.bump();
        BusiResourceCreator creator = new BusiResourceCreator();
        creator.setId(id);
        creator.setFlag(kind.name());
        creator.setPid(parent != null ? parent : prior == null ? Long.valueOf(0L) : prior.getParentResourceId());
        creator.setName(name != null ? name : prior == null ? String.valueOf(id) : prior.getName());
        creator.setLeaf(leaf != null ? leaf : prior == null || prior.isLeaf());
        if (prior != null) {
            creator.setExtraFlag(prior.getExtraFlag());
            creator.setExtraFlag1(prior.getExtraFlag1());
        }
        registerLocked(creator);
    }

    /** Remove catalog rows and grants after the corresponding business row is deleted. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void forgetPersisted(BusiResourceEnum kind, Long id) {
        forgetPersisted(kind,id,false);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void forgetPersisted(BusiResourceEnum kind, Long id, boolean isolated) {
        if (id == null || id <= 0) throw invalid();
        if (isolated && kind!=BusiResourceEnum.MENU) {
            dataPolicyRevision.bumpIsolatedDeletion(kind==BusiResourceEnum.DATASET?id:null,
                    kind==BusiResourceEnum.PANEL||kind==BusiResourceEnum.SCREEN?id:null);
        } else dataPolicyRevision.bump();
        String key = type(kind);
        if (kind == BusiResourceEnum.DATASET) {
            rowPolicies.deleteByDatasetId(id);
            columnPolicies.deleteByDatasetId(id);
        }
        grants.findByResourceTypeAndResourceId(key,id).forEach(grants::delete);
        resources.findByResourceTypeAndResourceId(key,id).ifPresent(resources::delete);
    }

    /**
     * Validate the entire business subtree before recursive deletion. Do not
     * rely on the parent grant alone when business and ACL trees diverge.
     */
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void requireDeleteSubtree(BusiResourceEnum kind,Long rootId,
                                     java.util.function.Function<Long,List<Long>> businessChildren) {
        if(kind==null||kind==BusiResourceEnum.MENU||rootId==null||rootId<=0||businessChildren==null)throw invalid();
        var actor=EnterpriseIdentityContext.require();
        dataPolicyRevision.lockCurrent();
        access.requireFreshActor(actor);
        String key=type(kind);
        ResourceEntity root=resources.findByResourceTypeAndResourceId(key,rootId).orElseThrow(this::notFound);
        Long org=root.getOrganizationId();
        requireWriteOrganization(kind, root, EnterpriseIdentityContext.requireVerifiedActor());
        record Entry(Long id,Long parent){}
        Deque<Entry> pending=new ArrayDeque<>();
        pending.add(new Entry(rootId,null));
        Set<Long> visited=new HashSet<>();
        while(!pending.isEmpty()){
            Entry entry=pending.removeFirst();
            if(entry.id()==null||entry.id()<=0||!visited.add(entry.id())||visited.size()>10000)throw invalid();
            ResourceEntity resource=resources.findByResourceTypeAndResourceId(key,entry.id()).orElseThrow(this::notFound);
            if(!Objects.equals(resource.getOrganizationId(),org)
                    ||entry.parent()!=null&&!Objects.equals(resource.getParentResourceId(),entry.parent()))throw forbidden();
            require(new BusiPerCheckDTO(entry.id(),kind,AuthEnum.MANAGE));
            List<Long> children=businessChildren.apply(entry.id());
            if(children==null||children.size()>10000||pending.size()+children.size()>10000)throw invalid();
            var catalogChildren = resources.findByResourceTypeAndParentResourceId(key,entry.id()).stream()
                    .map(ResourceEntity::getResourceId).collect(java.util.stream.Collectors.toSet());
            if (!catalogChildren.equals(new HashSet<>(children))) throw catalogConflict();
            for(Long child:children)pending.addLast(new Entry(child,entry.id()));
        }
    }

    public boolean mayRead(BusiResourceEnum kind, Long id) {
        return check(new BusiPerCheckDTO(id,kind,AuthEnum.READ));
    }

    public List<io.dataease.model.BusiNodeVO> filterBusinessTree(BusiResourceEnum kind,
                                                                List<io.dataease.model.BusiNodeVO> nodes) {
        if (currentActor() == null || nodes == null || kind == null || kind == BusiResourceEnum.MENU)
            return List.of();
        Set<Long> ids = new LinkedHashSet<>();
        Deque<io.dataease.model.BusiNodeVO> pending = new ArrayDeque<>(nodes);
        while (!pending.isEmpty()) {
            var node = pending.removeFirst();
            if (!ids.add(node.getId())) continue;
            if (node.getChildren() != null) pending.addAll(node.getChildren());
        }
        return filterBusinessTree(kind, nodes, currentBusinessPermissions(kind, ids), new HashSet<>());
    }

    private List<io.dataease.model.BusiNodeVO> filterBusinessTree(BusiResourceEnum kind,
            List<io.dataease.model.BusiNodeVO> nodes, Map<Long, PermissionValVO> permissions, Set<Long> visited) {
        if (nodes == null) return List.of();
        List<io.dataease.model.BusiNodeVO> result = new ArrayList<>();
        for (var node : nodes) {
            if (!visited.add(node.getId())) continue;
            var children = filterBusinessTree(kind, node.getChildren(), permissions, visited);
            if (Objects.equals(node.getId(),0L)) {
                long menu = AuthResourceEnum.valueOf(kind.name()).getMenuId();
                boolean writable = check(new BusiPerCheckDTO(menu,BusiResourceEnum.MENU,AuthEnum.MANAGE));
                node.setWeight(writable ? AuthEnum.MANAGE.getWeight() : AuthEnum.READ.getWeight());
                node.setExt(0);
                node.setChildren(children);
                result.add(node);
            } else {
                var permission = permissions.getOrDefault(node.getId(), new PermissionValVO(0, 0));
                if (permission.getWeight() >= AuthEnum.READ.getWeight()) {
                    node.setWeight(permission.getWeight());
                    node.setExt(permission.getExt());
                    node.setChildren(children);
                    result.add(node);
                } else {
                    // Preserve authorized descendants without revealing the hidden ancestor.
                    result.addAll(children);
                }
            }
        }
        return result;
    }

    @Transactional
    public void edit(io.dataease.api.permissions.auth.dto.BusiResourceEditor editor){
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        if(editor==null||editor.getId()==null)throw invalid();
        ResourceEntity entity=findByAnyType(editor.getId()).orElseThrow(this::notFound);
        requireManage(entity);
        if(StringUtils.isNotBlank(editor.getName()))entity.setName(editor.getName().trim());
        entity.setExtraFlag(editor.getExtraFlag());entity.setExtraFlag1(editor.getExtraFlag1());entity.setUpdatedAt(System.currentTimeMillis());resources.save(entity);
    }

    @Transactional
    public void move(BusiResourceMover mover){
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        if(mover==null||mover.getId()==null)throw invalid();
        ResourceEntity entity=findByAnyType(mover.getId()).orElseThrow(this::notFound);
        requireManage(entity);
        Long parent=mover.getPid()==null||mover.getPid()==0?null:mover.getPid();
        if(Objects.equals(parent,entity.getResourceId()))throw invalid();
        if(parent!=null){
            ResourceEntity parentEntity=resources.findByResourceTypeAndResourceId(entity.getResourceType(),parent).orElseThrow(this::notFound);
            if(parentEntity.isLeaf()||isDescendant(parentEntity,entity.getResourceId()))throw invalid();
            if(!inOrganization(parentEntity,entity.getOrganizationId()))throw forbidden();
            requireManage(parentEntity);
        }
        entity.setParentResourceId(parent);entity.setUpdatedAt(System.currentTimeMillis());resources.save(entity);
    }

    @Transactional
    public void delete(Long resourceId){
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        ResourceEntity entity=findByAnyType(resourceId).orElseThrow(this::notFound);
        requireManage(entity);
        if(!resources.findByResourceTypeAndParentResourceId(entity.getResourceType(),resourceId).isEmpty())throw invalid();
        grants.findByResourceTypeAndResourceId(entity.getResourceType(),resourceId).forEach(grants::delete);
        resources.delete(entity);
    }

    public boolean canDelete(Long resourceId){
        var actor = EnterpriseIdentityContext.verifiedActor();
        return findByAnyType(resourceId).map(r->{
            var kind=BusiResourceEnum.valueOf(r.getResourceType().toUpperCase(Locale.ROOT));
            return writeOrganizationMatches(kind,r,actor)
                    && check(new BusiPerCheckDTO(resourceId,kind,AuthEnum.MANAGE))
                    && resources.findByResourceTypeAndParentResourceId(r.getResourceType(),resourceId).isEmpty();
        }).orElse(false);
    }

    public List<ResourceVO> resourceTree(BusiResourceRequest request){
        String type=type(request==null?null:request.getFlag());
        EnterpriseIdentityContext.Identity actor=EnterpriseIdentityContext.require();
        if ("menu".equals(type)) return menuResourceTree(actor);
        List<ResourceEntity> manageable=new ArrayList<>(resources.findByResourceTypeOrderByNameAsc(type).stream()
                .filter(r->actor.systemAdmin()||canAuthorize(type,r.getResourceId())).toList());
        // Promote an authorized descendant to a root when its parent is not authorized.
        // Do not expose hidden folder identifiers or names as placeholders.
        Map<Long,ResourceVO> mapped=new LinkedHashMap<>();
        manageable.stream().sorted(Comparator.comparing(ResourceEntity::getName))
                .forEach(r->mapped.put(r.getResourceId(),resource(r,false)));
        List<ResourceVO> roots=new ArrayList<>();
        manageable.forEach(r->{ResourceVO node=mapped.get(r.getResourceId());ResourceVO parent=r.getParentResourceId()==null?null:mapped.get(r.getParentResourceId());if(parent==null)roots.add(node);else parent.getChildren().add(node);});
        return roots;
    }

    /** Build the permission editor from the live menu definitions, not internal catalog names. */
    private List<ResourceVO> menuResourceTree(EnterpriseIdentityContext.Identity actor) {
        Map<Long, CoreMenu> definitions = new HashMap<>();
        coreMenuRepository.findAll().forEach(menu -> definitions.put(menu.getId(), menu));
        Map<Long, ResourceEntity> catalog = new HashMap<>();
        resources.findByResourceTypeOrderByNameAsc("menu")
                .forEach(resource -> catalog.put(resource.getResourceId(), resource));

        List<CoreMenu> visible = definitions.values().stream()
                .filter(menu -> isDisplayedMenu(menu, definitions))
                .filter(menu -> !Objects.equals(menu.getId(),EnterpriseMenuBootstrap.ROOT) && !systemOnlyMenu(menu.getId()))
                .filter(menu -> catalog.containsKey(menu.getId()))
                .filter(menu -> actor.systemAdmin() || canAuthorize("menu", menu.getId()))
                .sorted(Comparator.comparing(CoreMenu::getMenuSort, Comparator.nullsLast(Integer::compareTo))
                        .thenComparing(CoreMenu::getId))
                .toList();
        Map<Long, ResourceVO> mapped = new LinkedHashMap<>();
        for (CoreMenu menu : visible) {
            ResourceVO node = resource(catalog.get(menu.getId()), false);
            String key = "i18n_menu." + menu.getName();
            String title = Translator.get(key);
            node.setName(key.equals(title) ? menu.getName() : title);
            node.setLeaf(!Objects.equals(menu.getType(), 1));
            mapped.put(menu.getId(), node);
        }
        List<ResourceVO> roots = new ArrayList<>();
        for (CoreMenu menu : visible) {
            ResourceVO node = mapped.get(menu.getId());
            ResourceVO parent = mapped.get(menu.getPid());
            if (parent == null) roots.add(node);
            else parent.getChildren().add(node);
        }
        pruneEmptyMenuGroups(roots);
        return roots;
    }

    static boolean isDisplayedMenu(CoreMenu menu, Map<Long, CoreMenu> definitions) {
        Set<Long> visited = new HashSet<>();
        CoreMenu current = menu;
        while (current != null && visited.add(current.getId())) {
            if (Boolean.TRUE.equals(current.getHidden())
                    || EnterpriseMenuBootstrap.EXCLUDED_EXTENSION_MENUS.contains(current.getId())) {
                return false;
            }
            Long parent = current.getPid();
            if (Objects.equals(parent, 0L)) return true;
            current = definitions.get(parent);
        }
        return false;
    }

    private void pruneEmptyMenuGroups(List<ResourceVO> nodes) {
        for (ResourceVO node : nodes) pruneEmptyMenuGroups(node.getChildren());
        nodes.removeIf(node -> !node.isLeaf() && node.getChildren().isEmpty());
    }

    public PermissionVO subjectPermission(BasePermissionRequest request){
        if(request==null||request.getId()==null)throw invalid();
        String type=type(request.getFlag());String subject=subjectType(request.getType());Long org=scopeOrg(request.getOid());
        requireSubjectDirectoryAccess();
        validateSubject(subject,request.getId(),org);
        List<ResourceGrantEntity> values=visibleSubjectGrants(subject,request.getId(),type,org);
        PermissionVO vo=new PermissionVO();
        vo.setPermissions(values.stream().filter(g->Objects.equals(g.getOrganizationId(),org))
                .map(this::permission).toList());
        List<PermissionOrigin> origins=new ArrayList<>();
        values.stream().filter(g->g.getOrganizationId()==null)
                .forEach(g->origins.add(new PermissionOrigin(g.getSubjectId(),subjectName(g),
                        "ROLE".equals(subject)?1:0,List.of(permission(g)))));
        // Display inherited role grants separately. Saving a user delta must never
        // turn these grants into direct user grants or revoke the role itself.
        if ("USER".equals(subject)) {
            for (RoleEntity role : memberships.rolesFor(request.getId(),org)) {
                if (!EnterpriseRoles.appliesToAssignment(role,org)) continue;
                var rolePermissions=visibleSubjectGrants("ROLE",role.getId(),type,org).stream()
                        .map(this::permission).toList();
                if (!rolePermissions.isEmpty()) origins.add(new PermissionOrigin(role.getId(),role.getName(),1,rolePermissions));
            }
        }
        vo.setPermissionOrigins(origins);
        return vo;
    }

    private List<ResourceGrantEntity> visibleSubjectGrants(String subject,Long id,String type,Long org) {
        return grants.findBySubjectTypeAndSubjectIdAndResourceType(subject,id,type).stream()
                .filter(g->Objects.equals(g.getOrganizationId(),org)||g.getOrganizationId()==null)
                .filter(g->canAuthorize(type,g.getResourceId()))
                .toList();
    }

    public PermissionVO resourcePermission(BasePermissionRequest request){
        if(request==null||request.getId()==null)throw invalid();
        String type=type(request.getFlag());
        requireAuthorize(type,request.getId());
        Long org=EnterpriseIdentityContext.require().organizationId();
        requireSubjectDirectoryAccess();
        String subject=subjectType(request.getType());
        List<ResourceGrantEntity> scopedGrants=grants.findByResourceTypeAndResourceId(type,request.getId()).stream()
                .filter(g->g.getOrganizationId()==null||Objects.equals(g.getOrganizationId(),org)).toList();
        List<ResourceGrantEntity> values=scopedGrants.stream().filter(g->subject.equals(g.getSubjectType())).toList();
        PermissionVO vo=new PermissionVO();
        vo.setPermissions(values.stream().filter(g->Objects.equals(g.getOrganizationId(),org))
                .map(this::subjectPermissionItem).toList());
        // Global grants cannot be revoked by the organization-scoped editor.
        List<PermissionOrigin> origins=new ArrayList<>();
        values.stream().filter(g->g.getOrganizationId()==null)
                .forEach(g->origins.add(new PermissionOrigin(g.getSubjectId(),subjectName(g),
                        "ROLE".equals(subject)?1:0,List.of(subjectPermissionItem(g)))));
        if ("USER".equals(subject)) {
            // Resolve role membership in bulk, restricted to actual organization members.
            // Inherited grants must never be serialized as editable direct user grants.
            var roleGrants=scopedGrants.stream()
                    .filter(g->"ROLE".equals(g.getSubjectType()))
                    .toList();
            if (!roleGrants.isEmpty()) {
                var roleIndex=new HashMap<Long,RoleEntity>();
                roles.findAllById(roleGrants.stream().map(ResourceGrantEntity::getSubjectId).distinct().toList())
                        .forEach(role->roleIndex.put(role.getId(),role));
                var memberIds=new HashSet<Long>();
                orgMembers.findByOrganizationId(org).forEach(member->memberIds.add(member.getUserId()));
                var roleUsers=new HashMap<Long,Set<Long>>();
                for (var assignment:roleAssignments.findByOrganizationId(org)) {
                    if (Objects.equals(assignment.getOrganizationId(),org)
                            && memberIds.contains(assignment.getUserId())
                            && EnterpriseRoles.appliesToAssignment(roleIndex.get(assignment.getRoleId()),org))
                        roleUsers.computeIfAbsent(assignment.getRoleId(),ignored->new LinkedHashSet<>()).add(assignment.getUserId());
                }
                for (var grant:roleGrants) {
                    var role=roleIndex.get(grant.getSubjectId());
                    if (role==null) continue;
                    var inherited=roleUsers.getOrDefault(role.getId(),Set.of()).stream().map(userId->{
                        var item=permission(grant);
                        item.setId(userId);
                        return item;
                    }).toList();
                    if (!inherited.isEmpty()) origins.add(new PermissionOrigin(role.getId(),role.getName(),1,inherited));
                }
            }
        }
        vo.setPermissionOrigins(origins);
        return vo;
    }

    @Transactional
    public void saveSubjectPermission(SubjectPermissionEditor editor){
        dataPolicyRevision.lockCurrent();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        if(editor==null||editor.getId()==null)throw invalid();
        String type=type(editor.getFlag());String subject=subjectType(editor.getType());Long org=scopeOrg(editor.getOid());
        requireSubjectDirectoryAccess();
        validateSubject(subject,editor.getId(),org);
        // The editor sends a delta (including explicit zero-weight revocations).
        // Omitted entries are unchanged, including internal route grants.
        for(PermissionItem permission:editor.getPermissions()==null?List.<PermissionItem>of():editor.getPermissions()){
            if(permission.getId()==null)continue;
            requireAuthorize(type,permission.getId());
            upsert(type,permission.getId(),subject,editor.getId(),org,permission.getWeight(),permission.getExt());
        }
    }

    @Transactional
    public void saveResourcePermission(ResourcePermissionEditor editor){
        dataPolicyRevision.lockCurrent();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        if(editor==null||editor.getResourceList()==null)throw invalid();
        String type=type(editor.getFlag());String subject=subjectType(editor.getType());
        Long org=EnterpriseIdentityContext.require().organizationId();
        requireSubjectDirectoryAccess();
        for(ResourceItemDTO resource:editor.getResourceList()){
            if(resource==null||resource.getId()==null)continue;
            resources.findByResourceTypeAndResourceId(type,resource.getId()).orElseThrow(this::notFound);
            requireAuthorize(type,resource.getId());
            for(BasePermissionItem permission:editor.getPermissions()==null?List.<BasePermissionItem>of():editor.getPermissions()){
                if(permission.getId()==null)continue;
                validateSubject(subject,permission.getId(),org);
                upsert(type,resource.getId(),subject,permission.getId(),org,permission.getWeight(),permission.getExt());
            }
        }
    }

    public List<ResourceItemVO> allResources(BasePermissionRequest request){
        BusiResourceRequest r=new BusiResourceRequest();r.setFlag(request==null?null:request.getFlag());
        List<ResourceItemVO> out=new ArrayList<>();for(ResourceVO root:resourceTree(r))flatten(root,out);return out;
    }

    public List<SubjectNode> subjects(SubjectRequest request){
        requireSubjectDirectoryAccess();
        EnterpriseIdentityContext.Identity actor=EnterpriseIdentityContext.require();String keyword=request==null?"":StringUtils.defaultString(request.getKeyword()).trim();
        if(request!=null&&request.getType()==1){
            return roles.findByOrganizationIdOrderByBuiltInDescNameAsc(actor.organizationId()).stream()
                    .filter(r->StringUtils.isBlank(keyword)||StringUtils.containsIgnoreCase(r.getName(),keyword))
                    .map(r -> {
                        SubjectNode node = new SubjectNode(r.getId(), actor.organizationId(), r.getName(), 1);
                        // Built-in roles here have editable grants, not implicit commercial root permissions.
                        node.setAttrs(Map.of("typeCode", EnterpriseRoles.effectiveType(r.getTypeCode()), "root", false));
                        return node;
                    }).toList();
        }
        return users.findAll().stream().filter(u->access.hasOrganization(u.getId(),actor.organizationId()))
                .filter(u->StringUtils.isBlank(keyword)||StringUtils.containsIgnoreCase(u.getName(),keyword)||StringUtils.containsIgnoreCase(u.getAccount(),keyword))
                .map(u -> {
                    SubjectNode node = new SubjectNode(u.getId(), actor.organizationId(), u.getName(), 0);
                    node.setAttrs(Map.of("account", u.getAccount()));
                    return node;
                }).toList();
    }

    public List<Long> authorizedUserIds(SubjectByResourceRequest request){
        if(request==null||request.getResourceId()==null)return List.of();
        String type=type(request.getResourceFlag());
        requireAuthorize(type,request.getResourceId());
        Long org=EnterpriseIdentityContext.require().organizationId();
        Set<Long> result=new LinkedHashSet<>();
        for(ResourceGrantEntity grant:grants.findByResourceTypeAndResourceId(type,request.getResourceId())){
            if(!grantInOrganization(grant,org))continue;
            if(grant.getSubjectType().equals("USER"))result.add(grant.getSubjectId());
            else if(grant.getSubjectType().equals("ROLE"))membershipsForRole(grant.getSubjectId(),org).forEach(result::add);
        }
        return result.stream().filter(uid->activeMember(uid,org)).toList();
    }

    public List<SubjectVO> allSubjects(Integer subjectType){
        requireSubjectDirectoryAccess();
        Long org=EnterpriseIdentityContext.require().organizationId();
        if(subjectType!=null&&subjectType==1)return roles.findByOrganizationIdOrderByBuiltInDescNameAsc(org).stream().map(r->new SubjectVO(r.getId(),1,r.getName(),null)).toList();
        return users.findAll().stream().filter(u->access.hasOrganization(u.getId(),org)).map(u->new SubjectVO(u.getId(),0,u.getName(),u.getAccount())).toList();
    }

    public List<ResourcePermissionVO> queryResourcePermission(ResourcePermissionRequest request){
        if(request==null||request.getResourceIds()==null)return List.of();
        String type=type(request.getResourceType());List<ResourcePermissionVO> result=new ArrayList<>();
        Long org=EnterpriseIdentityContext.require().organizationId();
        Map<Long,List<Long>> actualRoles=new HashMap<>();
        for(Long rid:request.getResourceIds()){
            requireAuthorize(type,rid);
            var scopedGrants=grants.findByResourceTypeAndResourceId(type,rid).stream()
                    .filter(g->grantInOrganization(g,org)).toList();
            for(UserReciVO target:request.getTargets()==null?List.<UserReciVO>of():request.getTargets()){
                if(target==null||target.getUserId()==null)throw invalid();
                Long uid=target.getUserId();
                if(!activeMember(uid,org))throw forbidden();
                // Role IDs in the request are not authority; always read current membership.
                List<Long> roleIds=actualRoles.computeIfAbsent(uid,key->memberships.roleIds(key,org));
                ResourcePermissionVO vo=new ResourcePermissionVO();vo.setResourceId(rid);vo.setUserId(uid);vo.setRoleIds(roleIds);
                vo.setEnable(scopedGrants.stream().anyMatch(g->("USER".equals(g.getSubjectType())&&Objects.equals(g.getSubjectId(),uid))
                        ||("ROLE".equals(g.getSubjectType())&&roleIds.contains(g.getSubjectId()))));result.add(vo);
            }
        }return result;
    }

    private boolean activeMember(Long userId, Long org) {
        if(userId==null||!access.hasOrganization(userId,org))return false;
        return users.findById(userId).map(u->u.isEnabled()&&!u.isLocked()).orElse(false);
    }

    private boolean grantInOrganization(ResourceGrantEntity grant, Long org) {
        return Objects.equals(grant.getOrganizationId(),org)||grant.getOrganizationId()==null;
    }

    private boolean hasAnyAccess(ResourceEntity r,String type){return Arrays.stream(AuthEnum.values()).anyMatch(a->check(new BusiPerCheckDTO(r.getResourceId(),BusiResourceEnum.valueOf(type.toUpperCase(Locale.ROOT)),a)));}
    private boolean covers(ResourceGrantEntity grant,AuthEnum requested){
        int weight=grant.getPermissionWeight();
        if (!validWeight(weight) || !validExt(grant.getPermissionExt())) return false;
        if(requested==AuthEnum.EXPORT||requested==AuthEnum.EXPORT_VIEW||requested==AuthEnum.EXPORT_DETAIL){
            if(weight>=AuthEnum.AUTH.getWeight())return true;
            if(weight<=AuthEnum.READ.getWeight())return false;
            int divisor=requested==AuthEnum.EXPORT?1:requested==AuthEnum.EXPORT_VIEW?10:100;
            return (grant.getPermissionExt()/divisor)%10>0;
        }
        return weight>=requested.getWeight();
    }
    private static boolean isRetiredMenu(String type, Long resourceId) {
        return "menu".equals(type) && resourceId != null && EnterpriseMenuBootstrap.RETIRED_MENUS.contains(resourceId);
    }

    private void requireManage(ResourceEntity resource){
        BusiResourceEnum resourceType;
        try { resourceType=BusiResourceEnum.valueOf(resource.getResourceType().toUpperCase(Locale.ROOT)); }
        catch(IllegalArgumentException | NullPointerException e){throw forbidden();}
        if(isRetiredMenu(type(resourceType),resource.getResourceId()))throw forbidden();
        var actor=EnterpriseIdentityContext.requireVerifiedActor();
        requireWriteOrganization(resourceType,resource,actor);
        require(new BusiPerCheckDTO(resource.getResourceId(),resourceType,AuthEnum.MANAGE));
    }

    /** Global administrator access is global for reads, but mutations of business
     * rows run under their owning organization's session. A system administrator
     * can switch to any organization without receiving a resource grant. */
    private void requireWriteOrganization(BusiResourceEnum kind, ResourceEntity resource,
                                          EnterpriseIdentityContext.Identity actor) {
        if (!writeOrganizationMatches(kind, resource, actor)) throw forbidden();
    }

    private boolean writeOrganizationMatches(BusiResourceEnum kind, ResourceEntity resource,
                                             EnterpriseIdentityContext.Identity actor) {
        return actor != null && (kind == BusiResourceEnum.MENU
                || resource.getOrganizationId() != null
                && Objects.equals(resource.getOrganizationId(), actor.organizationId()));
    }

    private boolean canAuthorize(String type,Long resourceId){
        EnterpriseIdentityContext.Identity actor=EnterpriseIdentityContext.verifiedActor();
        if(actor==null||resourceId==null)return false;
        BusiResourceEnum resourceType;
        try{resourceType=BusiResourceEnum.valueOf(type.toUpperCase(Locale.ROOT));}
        catch(IllegalArgumentException | NullPointerException e){return false;}
        if(resourceType==BusiResourceEnum.DATA_FILLING||isRetiredMenu(type(resourceType),resourceId))return false;
        return check(new BusiPerCheckDTO(resourceId,resourceType,AuthEnum.AUTH));
    }

    private void requireAuthorize(String type,Long resourceId){
        if(!canAuthorize(type,resourceId))throw forbidden();
    }

    private void requireSubjectDirectoryAccess(){
        EnterpriseIdentityContext.Identity actor=EnterpriseIdentityContext.require();
        if(actor.systemAdmin()||actor.organizationAdmin())return;
        boolean canDelegate=resources.findAll().stream()
                .anyMatch(r->canAuthorize(r.getResourceType(),r.getResourceId()));
        if(!canDelegate)throw forbidden();
    }
    private Long scopeOrg(Long requested){
        var actor=EnterpriseIdentityContext.require();
        Long org=requested==null?actor.organizationId():requested;
        // A menu grant in the active organization is not delegation authority in another organization.
        if(org==null||(!actor.systemAdmin()&&!Objects.equals(org,actor.organizationId())))throw forbidden();
        access.requireOrganizationAccess(org,false);
        return org;
    }
    private void validateSubject(String subject,Long id,Long org){if("USER".equals(subject)){access.requireUser(id);if(!access.hasOrganization(id,org))throw forbidden();}else{RoleEntity role=access.requireRole(id);if(!Objects.equals(role.getOrganizationId(),org))throw forbidden();}}
    static boolean validWeight(int weight) {
        return weight == 0 || Arrays.stream(AuthEnum.values()).anyMatch(a -> a.getWeight() == weight);
    }
    static boolean validExt(int ext) {
        return ext >= 0 && ext <= 111 && ext % 10 <= 1 && ext / 10 % 10 <= 1 && ext / 100 <= 1;
    }
    private void upsert(String type,Long resourceId,String subject,Long subjectId,Long org,int weight,int ext){
        if (!validWeight(weight) || !validExt(ext)) throw invalid();
        if ("USER".equals(subject) && !EnterpriseIdentityContext.requireVerifiedActor().systemAdmin()
                && access.isSystemAdmin(subjectId)) throw forbidden();
        if ("menu".equals(type) && weight>0 && (systemOnlyMenu(resourceId)
                || (Objects.equals(resourceId,EnterpriseMenuBootstrap.ROOT)&&weight>AuthEnum.READ.getWeight())))
            throw forbidden();
        // Zero and read-only cannot carry an independent export grant.
        if (weight <= AuthEnum.READ.getWeight()) ext = 0;
        // The UI uses the same AUTH control across resource types.
        if ("menu".equals(type) || "datasource".equals(type)) {
            if (weight >= AuthEnum.EXPORT.getWeight() && weight < AuthEnum.MANAGE.getWeight()) throw invalid();
            ext = 0;
        }
        ResourceEntity resource=resources.findByResourceTypeAndResourceId(type,resourceId).orElseThrow(this::notFound);
        if(!inOrganization(resource,org))throw forbidden();
        var existing=grants.findByResourceTypeAndResourceIdAndSubjectTypeAndSubjectIdAndOrganizationId(type,resourceId,subject,subjectId,org);
        if(weight<=0&&ext<=0&&existing.isEmpty())return;
        if(existing.isPresent()&&existing.get().getPermissionWeight()==weight&&existing.get().getPermissionExt()==ext)return;
        // Folder grants inherit into descendants. Only an actual dataset leaf
        // mutation has a known dependency boundary; everything else stays broad.
        if("dataset".equals(type)&&resource.isLeaf())dataPolicyRevision.bumpDataset(resourceId);
        else dataPolicyRevision.bump();
        if(weight<=0&&ext<=0){existing.ifPresent(grants::delete);return;}ResourceGrantEntity grant=existing.orElseGet(ResourceGrantEntity::new);
        if(grant.getId()==null)grant.setId(IDUtils.snowID());grant.setResourceType(type);grant.setResourceId(resourceId);grant.setSubjectType(subject);grant.setSubjectId(subjectId);grant.setOrganizationId(org);grant.setPermissionWeight(weight);grant.setPermissionExt(ext);grant.setCreatedBy(EnterpriseIdentityContext.require().userId());grant.setUpdatedAt(System.currentTimeMillis());grants.save(grant);
    }

    private PermissionItem permission(ResourceGrantEntity grant){PermissionItem item=new PermissionItem();item.setId(grant.getResourceId());item.setWeight(grant.getPermissionWeight());item.setExt(grant.getPermissionExt());item.setOid(grant.getOrganizationId());return item;}
    private PermissionItem subjectPermissionItem(ResourceGrantEntity grant){PermissionItem item=permission(grant);item.setId(grant.getSubjectId());return item;}
    private String subjectName(ResourceGrantEntity g){return "ROLE".equals(g.getSubjectType())?roles.findById(g.getSubjectId()).map(RoleEntity::getName).orElse(""):users.findById(g.getSubjectId()).map(UserEntity::getName).orElse("");}
    private ResourceVO resource(ResourceEntity entity,boolean disabled){ResourceVO vo=new ResourceVO();vo.setId(entity.getResourceId());vo.setName(entity.getName());vo.setLeaf(entity.isLeaf());vo.setExtraFlag(entity.getExtraFlag());vo.setDisabled(disabled);vo.setChildren(new ArrayList<>());return vo;}
    private void flatten(ResourceVO node,List<ResourceItemVO> out){ResourceItemVO item=new ResourceItemVO();item.setId(node.getId());item.setName(node.getName());out.add(item);if(node.getChildren()!=null)node.getChildren().forEach(c->flatten(c,out));}
    private Set<Long> membershipsForRole(Long roleId,Long org){return new HashSet<>(users.findAll().stream().filter(u->(org==null||access.hasOrganization(u.getId(),org))&&memberships.roleIds(u.getId(),org).contains(roleId)).map(UserEntity::getId).toList());}
    private Optional<ResourceEntity> findByAnyType(Long id){
        if(id==null)return Optional.empty();
        ResourceEntity match=null;
        for(BusiResourceEnum kind:BusiResourceEnum.values()){
            if (kind == BusiResourceEnum.DATA_FILLING) continue;
            String key=type(kind);
            if(isRetiredMenu(key,id))continue;
            var candidate=resources.findByResourceTypeAndResourceId(key,id);
            if(candidate.isEmpty())continue;
            // ID-only legacy operations must not guess which type to mutate.
            if(match!=null)return Optional.empty();
            match=candidate.get();
        }
        return Optional.ofNullable(match);
    }
    private boolean isDescendant(ResourceEntity candidate,Long ancestor){Set<Long> seen=new HashSet<>();ResourceEntity current=candidate;while(current!=null&&seen.add(current.getResourceId())){if(Objects.equals(current.getResourceId(),ancestor))return true;Long parent=current.getParentResourceId();current=parent==null?null:resources.findByResourceTypeAndResourceId(current.getResourceType(),parent).orElse(null);}return false;}
    private String subjectType(Integer type){if(type==null||type<0||type>1)throw invalid();return type==1?"ROLE":"USER";}
    private String type(BusiResourceEnum type){if(type==BusiResourceEnum.DATA_FILLING)throw forbidden();return type.name().toLowerCase(Locale.ROOT);}
    private String type(String flag){if(StringUtils.isBlank(flag))throw invalid();try{return type(Integer.valueOf(flag));}catch(NumberFormatException e){try{return type(BusiResourceEnum.valueOf(flag.toUpperCase(Locale.ROOT)));}catch(Exception ex){throw invalid();}}}
    private String type(Integer flag){if(flag==null)throw invalid();return type(Arrays.stream(BusiResourceEnum.values()).filter(v->v.getFlag()==flag).findFirst().orElseThrow(this::invalid));}
    private DEException invalid(){return DEException.of(ErrorCategory.VALIDATION,"i18n_error_parameter_invalid");}
    private DEException forbidden(){return DEException.of(ErrorCategory.FORBIDDEN,"i18n_error_forbidden");}
    private DEException notFound(){return DEException.of(ErrorCategory.NOT_FOUND,"i18n_error_resource_not_found");}
}
