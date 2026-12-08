package io.dataease.enterprise.web;

import io.dataease.api.permissions.auth.api.InteractiveAuthApi;
import io.dataease.api.permissions.auth.dto.*;
import io.dataease.api.permissions.auth.vo.*;
import io.dataease.constant.*;
import io.dataease.enterprise.domain.*;
import io.dataease.enterprise.repository.*;
import io.dataease.enterprise.security.*;
import io.dataease.enterprise.service.*;
import io.dataease.menu.dao.auto.entity.CoreMenu;
import io.dataease.menu.dao.auto.mapper.CoreMenuRepository;
import io.dataease.model.*;
import io.dataease.permission.util.V3UserUtil;
import io.dataease.utils.IDUtils;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Component("interactiveAuthServer")
public class EnterpriseInteractiveAuthServer implements InteractiveAuthApi {
    @jakarta.annotation.Resource
    private io.dataease.enterprise.security.DataPolicyRevision dataPolicyRevision;
    private final ResourceAuthorizationService authorization;
    private final ResourceRepository resources;
    private final ResourceGrantRepository grants;
    private final RoleRepository roles;
    private final UserRepository users;
    private final OrganizationRepository organizations;
    private final CoreMenuRepository menus;
    private final MenuPermissionService menuPermissions;
    private final EnterpriseAccessService access;

    public EnterpriseInteractiveAuthServer(ResourceAuthorizationService authorization,ResourceRepository resources,
                                           ResourceGrantRepository grants,RoleRepository roles,UserRepository users,
                                           OrganizationRepository organizations,CoreMenuRepository menus,
                                           MenuPermissionService menuPermissions,EnterpriseAccessService access){
        this.authorization=authorization;this.resources=resources;this.grants=grants;this.roles=roles;this.users=users;
        this.organizations=organizations;this.menus=menus;this.menuPermissions=menuPermissions;this.access=access;
    }

    @Override public List<Long> menuIds(){return menus.findAll().stream()
            .filter(m->!io.dataease.enterprise.init.EnterpriseMenuBootstrap.EXCLUDED_EXTENSION_MENUS.contains(m.getId()))
            .filter(m->!Boolean.TRUE.equals(m.getAuth())||menuPermissions.canRead(m.getId())).map(CoreMenu::getId).toList();}

    @Override
    public List<BusiNodeVO> resource(BusiNodeRequest request){
        BusiResourceEnum type=resourceType(request==null?null:request.getBusiFlag());
        EnterpriseIdentityContext.Identity actor=EnterpriseIdentityContext.requireVerifiedActor();
        String key = type.name().toLowerCase(Locale.ROOT);
        // The evaluator only accepts active-organization business rows for non-system users.
        // Avoid reading every organization's rows only to discard them after permission checks.
        List<ResourceEntity> candidates = actor.systemAdmin() || type == BusiResourceEnum.MENU
                ? resources.findByResourceTypeOrderByNameAsc(key)
                : resources.findByResourceTypeAndOrganizationIdOrderByNameAsc(key, actor.organizationId());
        Map<Long, PermissionValVO> permissions = type == BusiResourceEnum.MENU ? new HashMap<>()
                : authorization.currentBusinessPermissions(type, candidates.stream().map(ResourceEntity::getResourceId).toList());
        List<ResourceEntity> visible = candidates.stream()
                .filter(r -> type != BusiResourceEnum.MENU || !io.dataease.enterprise.init.EnterpriseMenuBootstrap.RETIRED_MENUS.contains(r.getResourceId()))
                .filter(r -> {
                    if (type == BusiResourceEnum.MENU)
                        permissions.put(r.getResourceId(), authorization.currentPermission(type, r.getResourceId()));
                    var permission = permissions.get(r.getResourceId());
                    return permission != null && permission.getWeight() >= AuthEnum.READ.getWeight();
                }).toList();
        Map<Long,BusiNodeVO> mapped=new LinkedHashMap<>();
        for(ResourceEntity r:visible)mapped.put(r.getResourceId(),node(r,permissions.get(r.getResourceId())));
        List<BusiNodeVO> roots=new ArrayList<>();
        for(ResourceEntity r:visible){BusiNodeVO current=mapped.get(r.getResourceId());BusiNodeVO parent=r.getParentResourceId()==null?null:mapped.get(r.getParentResourceId());if(parent==null)roots.add(current);else{if(parent.getChildren()==null)parent.setChildren(new ArrayList<>());parent.getChildren().add(current);}}
        return roots;
    }

    @Override public void saveResource(BusiResourceCreator creator){authorization.registerExisting(creator);}
    @Override public void editResource(BusiResourceEditor editor){authorization.confirmExistingEdit(editor);}
    @Override public void delResource(Long id){authorization.confirmExistingDelete(id);}
    @Override public boolean checkDel(Long id){return authorization.canDelete(id);}
    @Override public void moveResource(BusiResourceMover mover){authorization.confirmExistingMove(mover);}
    @Override public void checkAuth(BusiPerCheckDTO dto){authorization.require(dto);}
    @Override public void checkWriteDestination(BusiPerCheckDTO dto){
        if(dto==null||dto.getId()==null||dto.getBusiEnum()==null)throw access.forbidden();
        var actor=EnterpriseIdentityContext.requireVerifiedActor();
        access.requireFreshActor(actor);
        if(dto.getId()==0 || (Objects.equals(dto.getId(),actor.organizationId()) &&
                resources.findByResourceTypeAndResourceId(dto.getBusiEnum().name().toLowerCase(Locale.ROOT),dto.getId()).isEmpty())){
            long menuId=switch(dto.getBusiEnum()){
                case PANEL->AuthResourceEnum.PANEL.getMenuId();
                case SCREEN->AuthResourceEnum.SCREEN.getMenuId();
                case DATASET->AuthResourceEnum.DATASET.getMenuId();
                case DATASOURCE->AuthResourceEnum.DATASOURCE.getMenuId();
                default->throw access.forbidden();
            };
            authorization.require(new BusiPerCheckDTO(menuId,BusiResourceEnum.MENU,AuthEnum.MANAGE));
        }else{
            var target=resources.findByResourceTypeAndResourceId(dto.getBusiEnum().name().toLowerCase(Locale.ROOT),dto.getId())
                    .orElseThrow(access::forbidden);
            // Admin may inspect every organization, but writes use the selected organization.
            if(target.isLeaf()||!Objects.equals(target.getOrganizationId(),actor.organizationId()))throw access.forbidden();
            authorization.require(dto);
        }
    }

    @Override
    public void checkShareAuth(Long uid,BusiPerCheckDTO dto){
        UserEntity user=users.findById(uid).orElseThrow(SecurityException::new);
        if(!user.isEnabled()||!authorization.checkFor(uid,user.getDefaultOrgId(),dto))throw access.forbidden();
    }

    @Override
    public PermissionValVO queryAuth(Long id){
        if(id==null)return new PermissionValVO(0,0);
        EnterpriseIdentityContext.Identity actor=EnterpriseIdentityContext.get();
        Long userId=null;
        Long organizationId=null;
        if(actor!=null){
            userId=actor.userId();
            organizationId=actor.organizationId();
        }else if(V3UserUtil.getLink()!=null){
            if (!java.util.Objects.equals(id,V3UserUtil.getLink().resourceId())) return new PermissionValVO(0,0);
            userId=V3UserUtil.getLink().creator();
            organizationId=V3UserUtil.getLink().orgId();
        }
        if(userId==null||organizationId==null)return new PermissionValVO(0,0);
        BusiResourceEnum match=null;
        for(BusiResourceEnum type:BusiResourceEnum.values()){
            if(type==BusiResourceEnum.MENU&&io.dataease.enterprise.init.EnterpriseMenuBootstrap.RETIRED_MENUS.contains(id))continue;
            if(resources.findByResourceTypeAndResourceId(type.name().toLowerCase(Locale.ROOT),id).isPresent()){
                if(match!=null)return new PermissionValVO(0,0);
                match=type;
            }
        }
        return match==null?new PermissionValVO(0,0):authorization.permissionFor(userId,organizationId,id,match);
    }

    @Override
    public List<ResourceNodeVO> query2Root(Long id,Integer flag,Integer logOT){
        BusiResourceEnum type=resourceType(flag);String typeName=type.name().toLowerCase(Locale.ROOT);
        List<ResourceNodeVO> result=new ArrayList<>();Set<Long> seen=new HashSet<>();
        ResourceEntity current=resources.findByResourceTypeAndResourceId(typeName,id).orElse(null);
        while(current!=null&&seen.add(current.getResourceId())){
            if(!authorization.mayRead(type,current.getResourceId()))break;
            result.add(new ResourceNodeVO(current.getResourceId(),current.getName()));
            Long parent=current.getParentResourceId();current=parent==null?null:resources.findByResourceTypeAndResourceId(typeName,parent).orElse(null);
        }
        Collections.reverse(result);return result;
    }

    @Override public boolean checkEmpty(){
        return resources.findAll().stream().filter(r->!"menu".equals(r.getResourceType()))
                .noneMatch(r->authorization.mayRead(BusiResourceEnum.valueOf(r.getResourceType().toUpperCase(Locale.ROOT)),r.getResourceId()));
    }

    @Override
    public String OrgNameForResource(ExportTaskDTO task){
        if(task==null||task.getUserId()==null)return "";
        return users.findById(task.getUserId()).flatMap(u->organizations.findById(u.getDefaultOrgId())).map(OrganizationEntity::getName).orElse("");
    }

    @Override public void editResourceExtraFlag(BusiResourceEditor editor){authorization.confirmExistingEdit(editor);}

    @Override @Transactional
    public void batchAuthorize(BusiBatchAuthorizeRequest request){
        dataPolicyRevision.bump();
        access.requireFreshActor(EnterpriseIdentityContext.require());
        if(request==null||request.getOid()==null)return;
        var actor=EnterpriseIdentityContext.require();
        if(!actor.systemAdmin()&&!Objects.equals(actor.organizationId(),request.getOid()))throw access.forbidden();
        access.requireOrganizationAccess(request.getOid(),true);
        RoleEntity admin=roles.findByOrganizationIdOrderByBuiltInDescNameAsc(request.getOid()).stream()
                .filter(r->r.getTypeCode()==EnterpriseRoles.ORG_ADMIN).findFirst().orElseThrow();
        for(BusiBatchAuthorizeNode group:request.getNodeList()==null?List.<BusiBatchAuthorizeNode>of():request.getNodeList()){
            BusiResourceEnum type=resourceType(group.getFlag());
            for(Long id:group.getIdList()==null?List.<Long>of():group.getIdList()){
                authorization.require(new BusiPerCheckDTO(id,type,AuthEnum.AUTH));
                upsertAdminGrant(type,id,admin.getId(),request.getOid());
            }
        }
    }

    @Override public void revert(){}

    @Override
    public Boolean checkAiAuditAccess(Long actorId,Long currentOrg,Long proxyOrg,Long auditOrg){
        if(actorId==null||auditOrg==null)return false;
        if(access.isSystemAdmin(actorId))return true;
        Long scope=proxyOrg!=null?proxyOrg:currentOrg;
        return scope!=null&&access.hasOrganization(actorId,scope)&&access.isDescendantOrSelf(auditOrg,scope);
    }
    @Override public Boolean checkAiCommunityAllowed(Long actorId){return actorId!=null&&users.findById(actorId).map(UserEntity::isEnabled).orElse(false);}
    @Override
    public Boolean checkAiAllowed(Long actorId,Long orgId,Long proxyOrg,boolean configuration){
        if(!checkAiCommunityAllowed(actorId))return false;
        Long scope=proxyOrg!=null?proxyOrg:orgId;
        if(scope==null||!access.hasOrganization(actorId,scope)&&!access.isSystemAdmin(actorId))return false;
        if(!configuration)return true;
        return authorization.checkFor(actorId,scope,new BusiPerCheckDTO(AuthResourceEnum.AI_CONFIG.getMenuId(),BusiResourceEnum.MENU,AuthEnum.READ));
    }
    @Override public void checkAiCommunityAccess(Long actorId){if(!checkAiCommunityAllowed(actorId))throw access.forbidden();}
    @Override
    public List<AiOrganization> aiOrganizations(Long actorId,Long orgId,Long proxyOrg){
        Long scope=proxyOrg!=null?proxyOrg:orgId;
        return organizations.findAll().stream().filter(o->access.isSystemAdmin(actorId)||scope!=null&&access.isDescendantOrSelf(o.getId(),scope))
                .map(o->new AiOrganization(o.getId(),o.getName(),o.getParentId())).toList();
    }
    @Override public void checkAiAccess(Long actorId,Long orgId,Long proxyOrg,boolean configuration){if(!checkAiAllowed(actorId,orgId,proxyOrg,configuration))throw access.forbidden();}

    private BusiNodeVO node(ResourceEntity resource,PermissionValVO permission){
        BusiNodeVO vo=new BusiNodeVO();vo.setId(resource.getResourceId());vo.setName(resource.getName());vo.setLeaf(resource.isLeaf());
        vo.setWeight(permission.getWeight());vo.setExt(permission.getExt());vo.setExtraFlag(resource.getExtraFlag());vo.setExtraFlag1(resource.getExtraFlag1());
        vo.setType(resource.getResourceType());vo.setChildren(new ArrayList<>());return vo;
    }
    private BusiResourceEnum resourceType(String flag){
        if(flag==null)throw new IllegalArgumentException("resource type required");
        try{return BusiResourceEnum.valueOf(flag.toUpperCase(Locale.ROOT));}catch(Exception e){try{return resourceType(Integer.valueOf(flag));}catch(Exception ex){throw new IllegalArgumentException("invalid resource type");}}
    }
    private BusiResourceEnum resourceType(Integer flag){return Arrays.stream(BusiResourceEnum.values()).filter(v->v.getFlag()==flag).findFirst().orElseThrow(()->new IllegalArgumentException("invalid resource type"));}
    private void upsertAdminGrant(BusiResourceEnum type,Long resourceId,Long roleId,Long orgId){
        String name=type.name().toLowerCase(Locale.ROOT);
        ResourceEntity resource=resources.findByResourceTypeAndResourceId(name,resourceId).orElseThrow();
        if(type!=BusiResourceEnum.MENU&&!Objects.equals(resource.getOrganizationId(),orgId))throw access.forbidden();
        ResourceGrantEntity grant=grants.findByResourceTypeAndResourceIdAndSubjectTypeAndSubjectIdAndOrganizationId(name,resourceId,"ROLE",roleId,orgId).orElseGet(ResourceGrantEntity::new);
        if(grant.getId()==null)grant.setId(IDUtils.snowID());grant.setResourceType(name);grant.setResourceId(resourceId);grant.setSubjectType("ROLE");grant.setSubjectId(roleId);grant.setOrganizationId(orgId);
        grant.setPermissionWeight(AuthEnum.MANAGE.getWeight());grant.setCreatedBy(V3UserUtil.getUid());grant.setUpdatedAt(System.currentTimeMillis());grants.save(grant);
    }
}
