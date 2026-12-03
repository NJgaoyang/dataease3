package io.dataease.standalone;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.sql.DataSource;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.*;
import java.sql.Connection;
import java.sql.SQLException;

/** Local-only operational probe. Never exposes credentials or business data. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 4)
@ConditionalOnProperty(name = "dataease.standalone.web.enabled", havingValue = "true", matchIfMissing = true)
public class StandaloneReadiness extends OncePerRequestFilter {
    static final String HEALTH_PATH = "/standalone/health";
    private final Path marker = StandalonePaths.home().resolve("logs/dataease.ready");
    private final DataSource dataSource;
    private volatile boolean ready;

    public StandaloneReadiness(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Order(Ordered.LOWEST_PRECEDENCE)
    public void ready(ApplicationReadyEvent event) throws IOException, URISyntaxException {
        var context = event.getApplicationContext();
        if (!(context instanceof WebServerApplicationContext webContext)) {
            throw new IllegalStateException("Standalone readiness requires an embedded web server");
        }
        var environment = context.getEnvironment();
        String address = environment.getProperty("server.address", "127.0.0.1");
        InetAddress bindAddress = InetAddress.getByName(address);
        String host = bindAddress.isAnyLocalAddress()
                ? (bindAddress.getAddress().length == 16 ? "::1" : "127.0.0.1")
                : bindAddress.getHostAddress();
        String scheme = environment.getProperty("server.ssl.enabled", Boolean.class, false) ? "https" : "http";
        String contextPath = environment.getProperty("server.servlet.context-path", "");
        URI uri = new URI(scheme, null, host, webContext.getWebServer().getPort(),
                contextPath + HEALTH_PATH, null, null);
        Files.createDirectories(marker.getParent());
        Path temporary = Files.createTempFile(marker.getParent(), ".dataease-ready-", ".tmp");
        try {
            Files.writeString(temporary, ProcessHandle.current().pid() + "\n" + uri.toASCIIString() + "\n");
            Files.move(temporary, marker, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            ready = true;
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    @EventListener(ContextClosedEvent.class)
    public void closed(ContextClosedEvent event) throws IOException {
        if (event.getApplicationContext().getParent() != null) return;
        ready = false;
        if (Files.isRegularFile(marker)) {
            try (var reader = Files.newBufferedReader(marker)) {
                if (Long.toString(ProcessHandle.current().pid()).equals(reader.readLine())) {
                    Files.deleteIfExists(marker);
                }
            }
        }
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !(request.getContextPath() + HEALTH_PATH).equals(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader("Cache-Control", "no-store");
        // No authentication bypass for any other URI or for remote clients.
        if (!InetAddress.getByName(request.getRemoteAddr()).isLoopbackAddress()
                && !request.getRemoteAddr().equals(request.getLocalAddr())) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        if (!"GET".equals(request.getMethod())) {
            response.setHeader("Allow", "GET");
            response.setStatus(HttpServletResponse.SC_METHOD_NOT_ALLOWED);
            return;
        }
        response.setContentType("text/plain");
        response.setCharacterEncoding("UTF-8");
        if (!ready || !databaseReady()) {
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            return;
        }
        response.setStatus(HttpServletResponse.SC_OK);
        // The caller checks the PID so another service cannot satisfy the probe.
        response.getWriter().write(Long.toString(ProcessHandle.current().pid()));
    }

    boolean databaseReady() {
        try (Connection connection = dataSource.getConnection()) {
            return connection.isValid(2);
        } catch (SQLException | RuntimeException exception) {
            return false;
        }
    }
}
