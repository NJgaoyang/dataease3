package io.dataease.enterprise.web;

import io.dataease.enterprise.alert.AlertQuery;
import io.dataease.enterprise.alert.AlertService;
import io.dataease.enterprise.alert.AlertSpec;
import io.dataease.enterprise.security.EnterpriseEndpointAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.List;

import static io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION;

@RestController
@RequestMapping("/community/metric-alert")
@EnterpriseEndpointAccess
@RequiredArgsConstructor
public class MetricAlertServer {
    private final AlertService service;
    private final AlertQuery query;
    public record Toggle(boolean enabled) {}

    @GetMapping("/overview")
    @EnterpriseEndpointAccess(SESSION)
    public AlertService.Overview overview() { return service.overview(); }

    @GetMapping("/dashboards")
    @EnterpriseEndpointAccess(SESSION)
    public List<AlertQuery.Option> dashboards() {
        service.admin();
        return query.dashboards();
    }

    @GetMapping("/charts/{id}")
    @EnterpriseEndpointAccess(SESSION)
    public List<AlertQuery.Option> charts(@PathVariable Long id) {
        service.admin();
        return query.charts(id);
    }

    @GetMapping("/fields/{id}")
    @EnterpriseEndpointAccess(SESSION)
    public AlertQuery.Options fields(@PathVariable Long id) {
        service.admin();
        return query.options(id);
    }

    @PostMapping("/channels")
    @io.dataease.auth.ConfigurationSecurity(encryptedRequest = true)
    @EnterpriseEndpointAccess(SESSION)
    public void channel(@RequestBody AlertService.ChannelInput input) { service.addChannel(input); }

    @PostMapping("/channels/{id}/delete")
    @EnterpriseEndpointAccess(SESSION)
    public void removeChannel(@PathVariable Long id) { service.removeChannel(id); }

    @PostMapping("/channels/{id}/test")
    @EnterpriseEndpointAccess(SESSION)
    public AlertService.Feedback test(@PathVariable Long id) { return service.testChannel(id); }

    @PostMapping("/rules")
    @EnterpriseEndpointAccess(SESSION)
    public void create(@RequestBody AlertSpec spec) { service.save(null, spec); }

    @PostMapping("/rules/{id}")
    @EnterpriseEndpointAccess(SESSION)
    public void edit(@PathVariable Long id, @RequestBody AlertSpec spec) { service.save(id, spec); }

    @PostMapping("/rules/{id}/enable")
    @EnterpriseEndpointAccess(SESSION)
    public void enable(@PathVariable Long id, @RequestBody Toggle toggle) { service.enable(id, toggle.enabled()); }

    @PostMapping("/rules/{id}/delete")
    @EnterpriseEndpointAccess(SESSION)
    public void delete(@PathVariable Long id) { service.removeRule(id); }

    @PostMapping("/preview")
    @EnterpriseEndpointAccess(SESSION)
    public AlertService.Feedback preview(@RequestBody AlertSpec spec) { return service.preview(spec); }
}
