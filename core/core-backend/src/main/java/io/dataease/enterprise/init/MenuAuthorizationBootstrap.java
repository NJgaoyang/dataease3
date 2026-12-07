package io.dataease.enterprise.init;

import io.dataease.constant.AuthEnum;
import io.dataease.enterprise.domain.*;
import io.dataease.enterprise.repository.*;
import io.dataease.enterprise.security.EnterpriseRoles;
import io.dataease.enterprise.security.EnterpriseConstants;
import static io.dataease.enterprise.init.EnterpriseMenuBootstrap.*;
import io.dataease.menu.dao.auto.entity.CoreMenu;
import io.dataease.menu.dao.auto.mapper.CoreMenuRepository;
import io.dataease.utils.IDUtils;
import io.dataease.system.dao.auto.entity.CoreSysSetting;
import io.dataease.system.dao.auto.mapper.CoreSysSettingRepository;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Component
@Order(20)
public class MenuAuthorizationBootstrap implements ApplicationRunner {
    private final CoreMenuRepository menus;
    private final ResourceRepository resources;
    private final ResourceGrantRepository grants;
    private final RoleRepository roles;
    private final OrganizationRepository organizations;
    private final CoreSysSettingRepository settings;

    public MenuAuthorizationBootstrap(CoreMenuRepository menus,ResourceRepository resources,ResourceGrantRepository grants,
                                      RoleRepository roles,OrganizationRepository organizations,CoreSysSettingRepository settings){
        this.menus=menus;this.resources=resources;this.grants=grants;this.roles=roles;this.organizations=organizations;this.settings=settings;
    }

    @Override @Transactional
    public void run(ApplicationArguments args){
        List<CoreMenu> all=menus.findAll();
        Map<Long,CoreMenu> byId=new HashMap<>();all.forEach(m->byId.put(m.getId(),m));
        // Retired product menus must never be recreated by startup seeding.
        for (Long id : RETIRED_MENUS) {
            grants.findByResourceTypeAndResourceId("menu", id).forEach(grants::delete);
            resources.findByResourceTypeAndResourceId("menu", id).ifPresent(resources::delete);
        }
        for(CoreMenu menu:all)register(menu);
        for(OrganizationEntity org:organizations.findAll()) initializeOrganization(org.getId());
    }

    @Transactional
    public void initializeOrganization(Long orgId){
        String key="enterprise.menu.seed.v1."+orgId;
        if(settings.findByPkey(key).isPresent()){initializeLineage(orgId);return;}
        List<CoreMenu> all=menus.findAll();
        Map<Long,CoreMenu> byId=new HashMap<>();all.forEach(m->byId.put(m.getId(),m));
        List<RoleEntity> orgRoles=roles.findByOrganizationIdOrderByBuiltInDescNameAsc(orgId);
            for(RoleEntity role:orgRoles){
                if(!role.isBuiltIn())continue;
                if(role.getTypeCode()==EnterpriseRoles.ORG_ADMIN){
                    // Organization administrators may delegate only capabilities that are safe
                    // inside their organization. System-wide settings remain system-admin only.
                    grant(role,orgId,ROOT,AuthEnum.READ.getWeight());

                    Set<Long> delegable=new LinkedHashSet<>();
                    // Community BI capabilities.
                    delegable.addAll(subtreeMenus(all,byId,Set.of(2L,3L,5L,6L)));
                    // Organization-local administration implemented by this branch.
                    delegable.addAll(Set.of(ORG,MEMBER,AUTH,LINEAGE));

                    // AUTH is intentionally stronger than MANAGE: it allows the permission page
                    // to grant a subset of these menus to custom roles, but nothing outside this set.
                    delegable.forEach(menuId->grant(role,orgId,menuId,AuthEnum.AUTH.getWeight()));
                    continue;
                }
                Set<Long> targets=switch(role.getTypeCode()){
                    case EnterpriseRoles.ANALYST -> subtreeMenus(all,byId,Set.of(2L,3L,5L,6L,LINEAGE));
                    case EnterpriseRoles.USER -> subtreeMenus(all,byId,Set.of(2L,3L));
                    default -> Set.of();
                };
                int permission=role.getTypeCode()==EnterpriseRoles.USER?AuthEnum.READ.getWeight():AuthEnum.MANAGE.getWeight();
                targets.forEach(menuId->grant(role,orgId,menuId,permission));
            }
        settings.save(new CoreSysSetting(IDUtils.snowID(),key,"1","text",0));
        initializeLineage(orgId);
    }

    private void initializeLineage(Long orgId){
        String key="enterprise.menu.lineage.v1."+orgId;
        if(settings.findByPkey(key).isPresent()||menus.findById(LINEAGE).isEmpty())return;
        for(RoleEntity role:roles.findByOrganizationIdOrderByBuiltInDescNameAsc(orgId)){
            if(!role.isBuiltIn())continue;
            if(role.getTypeCode()==EnterpriseRoles.ORG_ADMIN)grant(role,orgId,LINEAGE,AuthEnum.AUTH.getWeight());
            else if(role.getTypeCode()==EnterpriseRoles.ANALYST)grant(role,orgId,LINEAGE,AuthEnum.READ.getWeight());
        }
        settings.save(new CoreSysSetting(IDUtils.snowID(),key,"1","text",0));
    }

    private void register(CoreMenu menu){
        if (RETIRED_MENUS.contains(menu.getId())) return;
        ResourceEntity resource=resources.findByResourceTypeAndResourceId("menu",menu.getId()).orElseGet(ResourceEntity::new);
        if(resource.getId()==null){resource.setId(IDUtils.snowID());resource.setCreatedAt(System.currentTimeMillis());}
        resource.setResourceType("menu");resource.setResourceId(menu.getId());resource.setParentResourceId(menu.getPid()==null||menu.getPid()==0?null:menu.getPid());
        resource.setName(menu.getName()==null?String.valueOf(menu.getId()):menu.getName());resource.setLeaf(menu.getType()!=1);
        resource.setUpdatedAt(System.currentTimeMillis());resources.save(resource);
    }

    private Set<Long> subtreeMenus(List<CoreMenu> all,Map<Long,CoreMenu> byId,Set<Long> roots){
        Set<Long> result=new HashSet<>();
        for(CoreMenu menu:all){
            Long current=menu.getId();Set<Long> seen=new HashSet<>();boolean matched=false;
            while(current!=null&&current!=0&&seen.add(current)){if(roots.contains(current)){matched=true;break;}CoreMenu node=byId.get(current);current=node==null?null:node.getPid();}
            if(matched){result.add(menu.getId());current=menu.getPid();while(current!=null&&current!=0&&seen.add(current)){result.add(current);CoreMenu node=byId.get(current);current=node==null?null:node.getPid();}}
        }
        return result;
    }

    private void grant(RoleEntity role,Long orgId,Long menuId,int permission){
        if (RETIRED_MENUS.contains(menuId)) return;
        Optional<ResourceGrantEntity> current=grants.findByResourceTypeAndResourceIdAndSubjectTypeAndSubjectIdAndOrganizationId("menu",menuId,"ROLE",role.getId(),orgId);
        if(current.isPresent())return;
        ResourceGrantEntity grant=new ResourceGrantEntity();
        if(grant.getId()==null)grant.setId(IDUtils.snowID());grant.setResourceType("menu");grant.setResourceId(menuId);grant.setSubjectType("ROLE");grant.setSubjectId(role.getId());
        grant.setOrganizationId(orgId);grant.setPermissionWeight(permission);grant.setPermissionExt(0);grant.setCreatedBy(EnterpriseConstants.BOOTSTRAP_ADMIN_USER_ID);grant.setUpdatedAt(System.currentTimeMillis());grants.save(grant);
    }
}
