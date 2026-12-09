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
    @PostMapping("/search")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public PerformanceMonitor.Result search(@RequestBody PerformanceMonitor.Search request) {
        return monitor.search(request);
    }
}
