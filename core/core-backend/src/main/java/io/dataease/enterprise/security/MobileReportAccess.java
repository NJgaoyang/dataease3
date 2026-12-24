package io.dataease.enterprise.security;

import io.dataease.ai.server.AiReportCombinationCanvasServer;
import io.dataease.api.chart.ChartDataApi;
import io.dataease.api.dataset.DatasetTreeApi;
import io.dataease.api.exportCenter.ExportCenterApi;
import io.dataease.api.visualization.DataVisualizationApi;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.regex.Pattern;

/** Mobile signals can only restrict access. Desktop requests still require normal export grants. */
public final class MobileReportAccess {
    private static final Pattern MOBILE_AGENT = Pattern.compile(
            "miniProgram|Android|iPhone|iPad|iPod|Mobile|Windows Phone", Pattern.CASE_INSENSITIVE);

    private MobileReportAccess() {}

    public static boolean mobileRequest(HttpServletRequest request) {
        if (request == null) return false;
        String agent = request.getHeader("User-Agent");
        return Boolean.parseBoolean(request.getHeader("X-DE-MOBILE"))
                || (agent != null && MOBILE_AGENT.matcher(agent).find());
    }

    public static boolean mobileRedirect(String redirect) {
        if (redirect == null || redirect.isBlank()) return false;
        URI uri = URI.create(redirect);
        if ("/index".equals(uri.getPath()) || "/panel/mobile".equals(uri.getPath())) return true;
        if (uri.getRawQuery() == null) return false;
        for (String pair : uri.getRawQuery().split("&")) {
            var parts = pair.split("=", 2);
            if (parts.length == 2 && "miniProgram".equals(URLDecoder.decode(parts[0], StandardCharsets.UTF_8))
                    && "1".equals(URLDecoder.decode(parts[1], StandardCharsets.UTF_8))) return true;
        }
        return false;
    }

    static boolean restricted(HttpServletRequest request) {
        var actor = EnterpriseIdentityContext.get();
        return (actor != null && actor.mobile()) || mobileRequest(request);
    }

    public static boolean restricted() {
        var attrs = RequestContextHolder.getRequestAttributes();
        return restricted(attrs instanceof ServletRequestAttributes servlet ? servlet.getRequest() : null);
    }

    static boolean exportOperation(Class<?> controller, String method) {
        if (ChartDataApi.class.isAssignableFrom(controller)) {
            return method.startsWith("innerExport") || method.equals("findExcelData");
        }
        if (ExportCenterApi.class.isAssignableFrom(controller)) {
            return Set.of("download", "generateDownloadUri", "retry").contains(method);
        }
        return (DatasetTreeApi.class.isAssignableFrom(controller) && method.equals("exportDataset"))
                || (DataVisualizationApi.class.isAssignableFrom(controller) && method.startsWith("export"))
                || (AiReportCombinationCanvasServer.class.isAssignableFrom(controller) && method.equals("export"));
    }
}
