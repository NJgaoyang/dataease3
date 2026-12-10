package io.dataease.enterprise.service;

import io.dataease.api.permissions.auth.dto.BusiPerCheckDTO;
import io.dataease.constant.*;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.menu.dao.auto.entity.CoreMenu;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
public class MenuPermissionService {
    private final ResourceAuthorizationService authorization;
    public MenuPermissionService(ResourceAuthorizationService authorization){this.authorization=authorization;}

    public boolean canRead(Long menuId){
        if(menuId==null||io.dataease.enterprise.init.EnterpriseMenuBootstrap.EXCLUDED_EXTENSION_MENUS.contains(menuId))return false;
        EnterpriseIdentityContext.Identity identity=EnterpriseIdentityContext.verifiedActor();
        if(identity==null)return false;
        if(identity.systemAdmin())return true;
        if(Objects.equals(menuId,io.dataease.enterprise.init.EnterpriseMenuBootstrap.PERFORMANCE))return false;
        return authorization.check(new BusiPerCheckDTO(menuId,BusiResourceEnum.MENU,AuthEnum.READ));
    }

    static boolean isRetiredMenuComponent(String component) {
        return component != null && component.matches(
                "^/?menu/(?:system/(?:report|sync)|setting/plugin|data/data-filling)(?:/.*)?$");
    }

    public List<CoreMenu> filterVisible(List<CoreMenu> menus){
        menus=menus.stream().filter(m->!io.dataease.enterprise.init.EnterpriseMenuBootstrap.EXCLUDED_EXTENSION_MENUS.contains(m.getId())
                && !isRetiredMenuComponent(m.getComponent())).toList();
        EnterpriseIdentityContext.Identity identity=EnterpriseIdentityContext.verifiedActor();
        if(identity==null)return List.of();
        if(identity.systemAdmin())return menus;
        menus=menus.stream().filter(m->!Objects.equals(m.getId(),io.dataease.enterprise.init.EnterpriseMenuBootstrap.PERFORMANCE)).toList();
        Map<Long,CoreMenu> byId=new HashMap<>();
        menus.forEach(m->byId.put(m.getId(),m));
        Set<Long> readable = authorization.currentReadableMenus(menus.stream()
                .filter(menu -> Boolean.TRUE.equals(menu.getAuth())).map(CoreMenu::getId).toList());
        Set<Long> visible=new HashSet<>();
        for(CoreMenu menu:menus){
            if(!Boolean.TRUE.equals(menu.getAuth())||readable.contains(menu.getId())){
                Long current=menu.getId();
                Set<Long> seen=new HashSet<>();
                while(current!=null&&current!=0&&seen.add(current)){
                    visible.add(current);
                    CoreMenu node=byId.get(current);
                    current=node==null?null:node.getPid();
                }
            }
        }
        return menus.stream().filter(m->visible.contains(m.getId())).toList();
    }
}
