package io.dataease.enterprise.web;

import io.dataease.enterprise.security.EnterpriseEndpointAccess;
import io.dataease.enterprise.service.MobileDashboardService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/community/mobile/dashboards")
@EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
public class MobileDashboardServer {
    private final MobileDashboardService dashboards;
    public MobileDashboardServer(MobileDashboardService dashboards) { this.dashboards = dashboards; }

    @GetMapping
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public List<MobileDashboardService.Dashboard> list(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return dashboards.list();
    }

    @GetMapping("/catalog")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public MobileDashboardService.Catalog catalog(@RequestParam(value = "revision", required = false) String revision,
                                                   HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return dashboards.catalog(revision);
    }

    @GetMapping("/{id}")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public MobileDashboardService.Dashboard preview(@PathVariable("id") Long id, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return dashboards.requireDashboard(id);
    }
}
