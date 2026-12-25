package io.dataease.enterprise.init;

import io.dataease.menu.dao.auto.entity.CoreMenu;
import io.dataease.menu.dao.auto.mapper.CoreMenuRepository;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Adds only capabilities implemented by the standalone enterprise layer.
 * Commercial-only menus are intentionally not exposed here.
 */
@Component
@Order(15)
public class EnterpriseMenuBootstrap implements ApplicationRunner {
    // Reuse the stable menu IDs referenced by AuthResourceEnum/@DeApiPath.
    public static final long ROOT = 7L;
    public static final long USER = 111L;
    public static final long ORG = 9L;
    public static final long MEMBER = 8L;
    public static final long AUTH = 920004L;
    public static final long VARIABLE = 920005L;
    public static final long AUDIT = 920006L;
    public static final long SECURITY = 920007L;
    public static final long SESSION = 920008L;
    public static final long EMAIL = 920009L;
    public static final long AUTHENTICATION = 920010L;
    public static final long LINEAGE = 920012L;
    public static final long PERFORMANCE = 920013L;
    public static final long METRIC_ALERT = 920015L;
    public static final long AI_REPORT = 920014L;
    public static final long REMOVED_PLUGIN_MENU = 28L;
    public static final long REMOVED_SPREADSHEET_MENU = 100L;
    public static final java.util.Set<Long> RETIRED_MENUS = java.util.Set.of(REMOVED_PLUGIN_MENU, REMOVED_SPREADSHEET_MENU);
    public static final java.util.Set<Long> EXCLUDED_EXTENSION_MENUS = java.util.Set.of(AUDIT, SECURITY, SESSION, EMAIL, AUTHENTICATION, REMOVED_PLUGIN_MENU, REMOVED_SPREADSHEET_MENU);

    private final CoreMenuRepository menus;
    public EnterpriseMenuBootstrap(CoreMenuRepository menus){this.menus=menus;}

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        List.of(
                menu(ROOT, 0L, 1, "system", null, 50, null, "/system", false, true, true),
                menu(USER, ROOT, 2, "sysuser", "menu/system/sysuser", 10, null, "user", false, true, true),
                menu(ORG, ROOT, 2, "org", "menu/system/org", 20, null, "org", false, true, true),
                menu(MEMBER, ROOT, 2, "user", "menu/system/member", 30, null, "member", false, true, true),
                menu(AUTH, ROOT, 2, "auth", "menu/system/auth", 40, null, "auth", false, true, true),
                menu(VARIABLE, ROOT, 2, "sysVariable", "menu/setting/variable", 50, null, "variable", false, true, true),
                menu(LINEAGE, 0L, 2, "lineage", "visualized/data/lineage", 5, null, "/lineage", false, true, true),
                menu(PERFORMANCE, 0L, 2, "performance", "performance", 45, null, "/performance", false, true, true),
                menu(METRIC_ALERT, 0L, 2, "metric-alert", "metric-alert", 46, null, "/metric-alert", false, true, true),
                menu(AI_REPORT, 0L, 2, "ai-report", "ai-report", 6, "dv-ai", "/ai-report", false, true, true)
        ).forEach(this::upsert);
        // Keep underlying authentication/audit safety services, but remove their additional product menus.
        for(Long id:EXCLUDED_EXTENSION_MENUS)menus.findById(id).ifPresent(menu->{menu.setHidden(true);menus.save(menu);});
    }

    private void upsert(CoreMenu desired) {
        CoreMenu menu=menus.findById(desired.getId()).orElseGet(CoreMenu::new);
        menu.setId(desired.getId());menu.setPid(desired.getPid());menu.setType(desired.getType());menu.setName(desired.getName());
        menu.setComponent(desired.getComponent());menu.setMenuSort(desired.getMenuSort());menu.setIcon(desired.getIcon());menu.setPath(desired.getPath());
        menu.setHidden(desired.getHidden());menu.setInLayout(desired.getInLayout());menu.setAuth(desired.getAuth());
        menus.save(menu);
    }

    private CoreMenu menu(Long id,Long pid,Integer type,String name,String component,Integer sort,String icon,String path,
                          boolean hidden,boolean inLayout,boolean auth){
        CoreMenu menu=new CoreMenu();menu.setId(id);menu.setPid(pid);menu.setType(type);menu.setName(name);menu.setComponent(component);
        menu.setMenuSort(sort);menu.setIcon(icon);menu.setPath(path);menu.setHidden(hidden);menu.setInLayout(inLayout);menu.setAuth(auth);return menu;
    }
}
