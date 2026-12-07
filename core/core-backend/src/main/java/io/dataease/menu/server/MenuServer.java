package io.dataease.menu.server;

import io.dataease.api.menu.MenuApi;
import io.dataease.api.menu.vo.MenuVO;
import io.dataease.menu.dao.auto.entity.CoreMenu;
import io.dataease.menu.manage.MenuManage;
import jakarta.annotation.Resource;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

@RestController
@RequestMapping("/menu")
public class MenuServer implements MenuApi {

    @Resource
    private MenuManage menuManage;
    @Resource
    private io.dataease.enterprise.security.QueryPolicyGuard queryPolicy;

    @Override
    public List<MenuVO> query() {
        var snapshot = queryPolicy.capturePermissions();
        List<CoreMenu> coreMenus = menuManage.coreMenus();
        var result = menuManage.query(new ArrayList<>(coreMenus));
        queryPolicy.requireCurrent(snapshot);
        return result;
    }
}
