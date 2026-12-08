package io.dataease.chart.server;

import io.dataease.api.chart.ChartDataApi;
import io.dataease.constant.AuthConstant;
import io.dataease.constant.CommonConstants;
import io.dataease.dataset.manage.PermissionManage;
import io.dataease.enterprise.security.ChartBatchContext;
import io.dataease.enterprise.security.EnterpriseEndpointAccess;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.enterprise.security.JdbcQueryCancellation;
import io.dataease.enterprise.security.QueryPolicyGuard;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import io.dataease.exception.ErrorResponses;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.i18n.Translator;
import io.dataease.permission.model.V3BaseUser;
import io.dataease.permission.util.V3UserUtil;
import io.dataease.utils.LogUtil;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Ordinary authenticated dashboard reads only. Single-query guard remains authoritative. */
@RestController
@EnterpriseEndpointAccess
public class ChartBatchServer {
    static final int MAX_ITEMS = 8;
    private final ChartDataApi charts;
    private final QueryPolicyGuard policy;
    private final PermissionManage permissions;
    private final boolean enabled;
    private final long timeoutSeconds;
    private final ThreadPoolExecutor workers;
    private final Semaphore admission = new Semaphore(8);

    public ChartBatchServer(ChartDataApi charts, QueryPolicyGuard policy, PermissionManage permissions,
                            @Value("${dataease.query.batch.enabled:false}") boolean enabled,
                            @Value("${dataease.query.batch.timeout-seconds:90}") long timeoutSeconds) {
        this.charts = charts;
        this.policy = policy;
        this.permissions = permissions;
        this.enabled = enabled;
        this.timeoutSeconds = Math.max(5, Math.min(120, timeoutSeconds));
        AtomicInteger count = new AtomicInteger();
        this.workers = new ThreadPoolExecutor(8, 8, 30, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(64), task -> {
                    Thread thread = new Thread(task, "chart-batch-" + count.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                }, new ThreadPoolExecutor.AbortPolicy());
        workers.allowCoreThreadTimeOut(true);
    }

    public record Item(String requestId, ChartViewDTO chart) {}
    public record ItemResult(String requestId, int code, String msg, ChartViewDTO data) {}
    public record BatchResult(boolean available, List<ItemResult> items) {}
    private record Job(Item item, Long datasetId, Future<ItemResult> future) {}

    @PostMapping("/chartData/getData/batch")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public BatchResult batch(@RequestBody List<Item> items, HttpServletRequest request) {
        // No share, proxy, embedded or unverified identities. No user identity comes from JSON.
        var actor = EnterpriseIdentityContext.requireVerifiedActor();
        if (actor.sessionId() == null || request.getHeader("X-EMBEDDED-TOKEN") != null
                || request.getHeader("X-DE-ADMIN-PROXY") != null
                || io.dataease.utils.ServletUtils.isEmbeddedRequest()) throw denied();
        var snapshot = policy.capture();
        if (!enabled) return new BatchResult(false, List.of());
        validate(items);
        if (!admission.tryAcquire()) {
            // Saturation is a failure, NOT an opt-out: retrying all queries separately
            // would bypass the bounded batch admission and amplify database load.
            policy.requireCurrent(snapshot);
            return new BatchResult(true, items.stream()
                    .map(item -> failure(item, ErrorCategory.UPSTREAM)).toList());
        }
        var jobs = new ArrayList<Job>();
        var results = new ArrayList<ItemResult>();
        var datasets = new LinkedHashSet<Long>();
        var originalUser = V3UserUtil.getUser();
        var user = originalUser == null ? null : new V3BaseUser(originalUser.getId(),
                originalUser.getOid(), originalUser.getAccount(), originalUser.getName(), originalUser.getEnable());
        String token = request.getHeader(AuthConstant.TOKEN_KEY);
        Locale locale = LocaleContextHolder.getLocale();
        var readState = new PermissionManage.BatchReadState();
        var metadata = new ChartBatchContext.MetadataReadState(snapshot);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        try {
            for (Item item : items) {
                try {
                    Long datasetId = item.chart().getTableId();
                    Future<ItemResult> future = workers.submit(() -> execute(item, snapshot, token, user, locale, readState, metadata));
                    jobs.add(new Job(item, datasetId, future));
                } catch (RejectedExecutionException e) {
                    results.add(failure(item, ErrorCategory.UPSTREAM));
                }
            }
            for (Job job : jobs) {
                ItemResult result;
                try {
                    long remaining = Math.max(0L, deadline - System.nanoTime());
                    result = job.future().get(remaining, TimeUnit.NANOSECONDS);
                } catch (TimeoutException e) {
                    cancel(job);
                    result = failure(job.item(), ErrorCategory.UPSTREAM_TIMEOUT);
                } catch (ExecutionException | CancellationException e) {
                    result = failure(job.item(), ErrorCategory.INTERNAL);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw DEException.of(ErrorCategory.UPSTREAM, "i18n_error_internal");
                }
                results.add(result);
                if (result.code() == 0) datasets.add(job.datasetId());
            }
            // All worker results use the SAME committed generation. Do not release any
            // results if the session/revision changed while another item was running.
            policy.requireCurrentScoped(snapshot, datasets);
            return new BatchResult(true, List.copyOf(results));
        } finally {
            for (Job job : jobs) if (!job.future().isDone()) cancel(job);
            workers.purge();
            admission.release();
        }
    }

    static void validate(List<Item> items) {
        if (items == null || items.isEmpty() || items.size() > MAX_ITEMS) throw invalid();
        Set<String> ids = new HashSet<>();
        for (Item item : items) {
            if (item == null || item.requestId() == null || !item.requestId().matches("[0-9a-f]{32}")
                    || !ids.add(item.requestId()) || item.chart() == null) throw invalid();
            ChartViewDTO chart = item.chart();
            if (chart.getId() == null || chart.getId() <= 0 || chart.getSceneId() == null || chart.getSceneId() <= 0
                    || chart.getTableId() == null || chart.getTableId() <= 0
                    || Boolean.TRUE.equals(chart.getIsPlugin()) || Boolean.TRUE.equals(chart.getIsExcelExport())
                    || CommonConstants.VIEW_DATA_FROM.TEMPLATE.equalsIgnoreCase(chart.getDataFrom())) throw invalid();
        }
    }

    private ItemResult execute(Item item, QueryPolicyGuard.Snapshot snapshot, String token,
                               V3BaseUser user, Locale locale, PermissionManage.BatchReadState readState,
                               ChartBatchContext.MetadataReadState metadata) {
        try (var context = ChartBatchContext.open(snapshot, token, item.requestId(), user, locale, metadata);
             var reads = permissions.openBatchReadScope(readState)) {
            JdbcQueryCancellation.requireNotCancelled();
            // Calls the existing Spring-proxied service: resource checks, row/column rules,
            // user binding, SQL generation, result encoding and policy recheck are unchanged.
            ChartViewDTO data = charts.getData(item.chart());
            JdbcQueryCancellation.requireNotCancelled();
            if (data == null) return failure(item, ErrorCategory.INTERNAL);
            return new ItemResult(item.requestId(), 0, null, data);
        } catch (DEException e) {
            ErrorCategory category = ErrorResponses.category(e);
            return failure(item, category == null ? ErrorCategory.INTERNAL : category);
        } catch (Exception e) {
            LogUtil.error("Chart batch item failed", e);
            return failure(item, ErrorCategory.INTERNAL);
        }
    }

    private ItemResult failure(Item item, ErrorCategory category) {
        // No raw SQL, exception message, credentials or unauthorized metadata in a failure.
        String key = switch (category) {
            case FORBIDDEN -> "i18n_error_forbidden";
            case UNAUTHENTICATED -> "i18n_user_not_logged_in";
            case CONFLICT -> "i18n_error_version_conflict";
            case VALIDATION -> "i18n_error_invalid_parameter";
            default -> "i18n_data_error";
        };
        return new ItemResult(item.requestId(), category.code(), Translator.get(key), null);
    }

    private void cancel(Job job) {
        try { JdbcQueryCancellation.cancel(job.item().requestId()); }
        catch (Exception e) { LogUtil.error("Chart batch cancellation failed", e); }
        finally { job.future().cancel(true); }
    }

    private static DEException invalid() {
        return DEException.of(ErrorCategory.VALIDATION, "i18n_error_invalid_parameter");
    }
    private static DEException denied() {
        return DEException.of(ErrorCategory.FORBIDDEN, "i18n_error_forbidden");
    }

    @PreDestroy
    public void shutdown() { workers.shutdownNow(); }
}
