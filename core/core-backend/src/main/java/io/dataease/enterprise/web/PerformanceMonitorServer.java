package io.dataease.enterprise.web;

import io.dataease.constant.AuthEnum;
import io.dataease.enterprise.security.EnterpriseEndpointAccess;
import io.dataease.enterprise.security.VisualizationResourceGuard;
import io.dataease.enterprise.service.PerformanceMonitor;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/community/performance")
@EnterpriseEndpointAccess
public class PerformanceMonitorServer {
    private final PerformanceMonitor monitor;
    private final VisualizationResourceGuard guard;
    public PerformanceMonitorServer(PerformanceMonitor monitor, VisualizationResourceGuard guard) {
        this.monitor=monitor;this.guard=guard;
    }
    public record Report(Long reportId,String trace,long elapsedMs,boolean success) {}
    @PostMapping("/report")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public void report(@RequestBody Report request) {
        if (request==null || request.reportId()==null || !PerformanceMonitor.validTrace(request.trace())
                || request.elapsedMs()<0 || request.elapsedMs()>600000)
            throw DEException.of(ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        guard.canvas(request.reportId(),AuthEnum.READ);
        monitor.report(request.reportId(),request.trace(),request.elapsedMs(),request.success());
    }
    @PostMapping("/client")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public void client(@RequestBody java.util.List<PerformanceMonitor.ClientEvent> events) {
        if(events==null || events.isEmpty() || events.size()>32)
            throw DEException.of(ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        var reports=new java.util.HashSet<Long>();
        for(var event:events) {
            if(event==null || event.reportId()==null || event.reportId()<=0
                    || !PerformanceMonitor.validTrace(event.trace())
                    || event.elapsedMs()<0 || event.elapsedMs()>600000
                    || !PerformanceMonitor.validStages(event.stages())
                    || !(("FIRST_PAINT".equals(event.kind()) || "REPORT".equals(event.kind())) && event.chartId()==null && event.queryId()==null
                        || "CHART_CLIENT".equals(event.kind()) && event.chartId()!=null && event.chartId()>0
                           && PerformanceMonitor.validTrace(event.queryId())))
                throw DEException.of(ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
            reports.add(event.reportId());
        }
        for(Long id:reports)guard.canvas(id,AuthEnum.READ);
        events.forEach(monitor::client);
    }
    @GetMapping("/runtime")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public PerformanceMonitor.RuntimeInfo runtime(jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return monitor.runtimeInfo();
    }

    @PostMapping("/search")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public PerformanceMonitor.Result search(@RequestBody PerformanceMonitor.Search request) {
        return monitor.search(request);
    }
}
