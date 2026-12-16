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
    static final int MIN_WORKERS = 2;
    static final int MAX_WORKERS = 8;
    private final ChartDataApi charts;
    private final QueryPolicyGuard policy;
    @jakarta.annotation.Resource
    private io.dataease.enterprise.service.PerformanceMonitor performanceMonitor;
    private final PermissionManage permissions;
    private final boolean enabled;
    @Value("${dataease.query.batch.progressive-enabled:true}")
    private boolean progressiveEnabled = true;
    @Value("${dataease.query.batch.stream-enabled:false}")
    private boolean streamEnabled;
    @jakarta.annotation.Resource
    private com.fasterxml.jackson.databind.ObjectMapper json;
    private final long timeoutSeconds;
    private final ThreadPoolExecutor workers;
    private final Semaphore admission = new Semaphore(8);
    private final ConcurrentMap<String, ProgressiveBatch> progressive = new ConcurrentHashMap<>();
    private final ScheduledExecutorService reaper = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "chart-batch-reaper");
        thread.setDaemon(true);
        return thread;
    });

    public ChartBatchServer(ChartDataApi charts, QueryPolicyGuard policy, PermissionManage permissions,
                            @Value("${dataease.query.batch.enabled:false}") boolean enabled,
                            @Value("${dataease.query.batch.timeout-seconds:90}") long timeoutSeconds) {
        this.charts = charts;
        this.policy = policy;
        this.permissions = permissions;
        this.enabled = enabled;
        this.timeoutSeconds = Math.max(5, Math.min(120, timeoutSeconds));
        AtomicInteger count = new AtomicInteger();
        this.workers = new ThreadPoolExecutor(MIN_WORKERS, MAX_WORKERS, 30, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(64), task -> {
                    Thread thread = new Thread(task, "chart-batch-" + count.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                }, new ThreadPoolExecutor.AbortPolicy());
        workers.allowCoreThreadTimeOut(true);
        reaper.scheduleWithFixedDelay(this::maintainWorkers, 2, 2, TimeUnit.SECONDS);
    }

    public record Item(String requestId, ChartViewDTO chart) {}
    public record ItemResult(String requestId, int code, String msg, ChartViewDTO data) {}
    public record BatchResult(boolean available, List<ItemResult> items) {}
    private record Job(Item item, Long datasetId, Future<ItemResult> future) {}
    public record BatchHandle(boolean available, String batchId, List<ItemResult> items, boolean done) {}
    public record BatchPoll(String batchId) {}
    private static final class ProgressiveBatch {
        final QueryPolicyGuard.Snapshot snapshot;
        final long deadline;
        int totalItems;
        int deliveryCount;
        Long reportId;
        String trace;
        final Map<Future<ItemResult>, Job> jobs = new LinkedHashMap<>();
        final List<ItemResult> ready = new ArrayList<>();
        final BlockingQueue<Future<ItemResult>> completed = new LinkedBlockingQueue<>();
        ProgressiveBatch(QueryPolicyGuard.Snapshot snapshot, long deadline) {
            this.snapshot = snapshot;
            this.deadline = deadline;
        }
    }

    /**
     * Two-phase delivery uses normal authenticated JSON requests, not an HTTP
     * streaming response. The original batch API remains compatible.
     */
    @PostMapping("/chartData/getData/batch/start")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public BatchHandle start(@RequestBody List<Item> items, HttpServletRequest request) {
        requireBatchActor(request);
        var snapshot = policy.capture();
        return startWithSnapshot(items,request,snapshot,initialWaitMillis(request.getParameter("waitMs")),"start");
    }

    private BatchHandle startWithSnapshot(List<Item> items,HttpServletRequest request,QueryPolicyGuard.Snapshot snapshot,
                                          long waitMs,String phase) {
        if (!enabled || !progressiveEnabled) return new BatchHandle(false, null, List.of(), true);
        validate(items);
        if (!admission.tryAcquire()) {
            policy.requireCurrent(snapshot);
            return new BatchHandle(true, null, items.stream()
                    .map(item -> failure(item, ErrorCategory.UPSTREAM)).toList(), true);
        }
        String id = UUID.randomUUID().toString();
        var batch = new ProgressiveBatch(snapshot, System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds));
        batch.totalItems=items.size();
        batch.reportId=items.getFirst().chart().getSceneId();
        batch.trace=items.getFirst().chart().getMonitorTraceId();
        if(items.stream().anyMatch(item->!Objects.equals(batch.reportId,item.chart().getSceneId())
                || !Objects.equals(batch.trace,item.chart().getMonitorTraceId()))) {
            batch.reportId=null;batch.trace=null;
        }
        boolean registered = false;
        try {
            var original = V3UserUtil.getUser();
            var user = original == null ? null : new V3BaseUser(original.getId(), original.getOid(),
                    original.getAccount(), original.getName(), original.getEnable());
            String token = request.getHeader(AuthConstant.TOKEN_KEY);
            Locale locale = LocaleContextHolder.getLocale();
            var readState = new PermissionManage.BatchReadState();
            var metadata = new ChartBatchContext.MetadataReadState(snapshot);
            for (Item item : items) {
                try {
                    var future = submitWorker(() -> execute(item, snapshot, token, user, locale, readState, metadata), batch.completed);
                    batch.jobs.put(future, new Job(item, item.chart().getTableId(), future));
                } catch (RejectedExecutionException saturated) {
                    batch.ready.add(failure(item, ErrorCategory.UPSTREAM));
                }
            }
            // Older clients still receive an immediate handle. New clients can hold
            // the first HTTP response briefly and receive the first completed charts
            // directly, avoiding a second authentication/HTTP round trip.
            BatchHandle first;
            if (waitMs > 0) {
                try {
                    first = collect(batch, id, waitMs, phase);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw DEException.of(ErrorCategory.UPSTREAM, "i18n_error_internal");
                }
            } else {
                policy.requireCurrent(snapshot);
                first = batch.jobs.isEmpty()
                        ? new BatchHandle(true, null, List.copyOf(batch.ready), true)
                        : new BatchHandle(true, id, List.of(), false);
            }
            if(waitMs==0) {
                batch.deliveryCount++;
                if(performanceMonitor!=null)performanceMonitor.batchDelivery(id,batch.reportId,batch.trace,batch.totalItems,
                        first.items().size(),batch.jobs.size(),batch.deliveryCount,false,0,0);
            }
            if (first.done()) return first;
            progressive.put(id, batch);
            registered = true;
            return first;
        } finally {
            if (!registered) {
                try { cancelOutstanding(batch); }
                finally { admission.release(); }
            }
        }
    }

    /** Synchronous servlet streaming keeps the original authenticated request context.
     * Existing bounded admission, workers, deadline and cancellation still apply.
     * No new worker pool and no fallback after a partially delivered stream. */
    @PostMapping("/chartData/getData/batch/stream")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public void stream(@RequestBody List<Item> items,HttpServletRequest request,
                       jakarta.servlet.http.HttpServletResponse response) throws java.io.IOException {
        requireBatchActor(request);
        var snapshot=policy.capture();
        if(!streamEnabled || !enabled || !progressiveEnabled) {
            response.setStatus(200);
            response.setContentType("application/x-ndjson");
            response.getOutputStream().write("{\"available\":false,\"done\":true,\"items\":[]}\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return;
        }
        validate(items);
        var ids=new HashMap<String,Long>();
        items.forEach(item->ids.put(item.requestId(),item.chart().getTableId()));
        String handle=null;
        String streamId=UUID.randomUUID().toString();
        int frame=0,delivered=0;
        Long report=items.getFirst().chart().getSceneId();
        String trace=items.getFirst().chart().getMonitorTraceId();
        if(items.stream().anyMatch(item->!Objects.equals(items.getFirst().chart().getSceneId(),item.chart().getSceneId())
                || !Objects.equals(items.getFirst().chart().getMonitorTraceId(),item.chart().getMonitorTraceId()))) {
            report=null;trace=null;
        }
        var writer=json.writer().without(com.fasterxml.jackson.databind.SerializationFeature.INDENT_OUTPUT);
        try {
            long collectStarted=System.nanoTime();
            var page=startWithSnapshot(items,request,snapshot,900,"stream");
            handle=page.batchId();
            response.setContentType("application/x-ndjson");
            response.setCharacterEncoding("UTF-8");
            response.setHeader("Cache-Control","no-store, no-transform");
            response.setHeader("X-Accel-Buffering","no");
            for(;;){
                // Serialize only the completed cohort before the last live check.
                byte[] data=writer.writeValueAsBytes(page.items());
                if(data.length>16*1024*1024)throw new java.io.IOException("Chart stream frame too large");
                var datasets=page.items().stream().filter(item->item.code()==0)
                        .map(item->ids.get(item.requestId())).filter(Objects::nonNull).distinct().toList();
                long verifyStarted=System.nanoTime();
                var versions=policy.requireStreamCurrent(snapshot,datasets);
                long verified=System.nanoTime();
                String scope=datasets.isEmpty()?null:versions.broad()+";"+versions.datasets().entrySet().stream()
                        .map(entry->entry.getKey()+":"+entry.getValue()).collect(java.util.stream.Collectors.joining(","));
                var prefix=new LinkedHashMap<String,Object>();
                prefix.put("available",page.available());prefix.put("done",page.done());
                prefix.put("revision",Long.toString(versions.security()));
                prefix.put("scope",scope);
                byte[] header=writer.writeValueAsBytes(prefix);
                var out=response.getOutputStream();
                out.write(header,0,header.length-1);
                out.write(",\"items\":".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                out.write(data);out.write('}');out.write('\n');out.flush();
                delivered+=page.items().size();
                frame++;
                if(performanceMonitor!=null)performanceMonitor.batchDelivery(streamId,report,trace,items.size(),
                        page.items().size(),Math.max(0,items.size()-delivered),frame,false,true,
                        (verifyStarted-collectStarted)/1_000_000,(verified-verifyStarted)/1_000_000);
                if(page.done())break;
                collectStarted=System.nanoTime();
                var batch=progressive.get(handle);
                if(batch==null)throw denied();
                synchronized(batch) {
                    if(progressive.get(handle)!=batch)throw denied();
                    page=collect(batch,handle,750,"stream");
                    if(page.done())closeProgressive(handle,batch);
                }
            }
        }catch(InterruptedException interrupted){
            Thread.currentThread().interrupt();
            if(!response.isCommitted())throw DEException.of(ErrorCategory.UPSTREAM,"i18n_error_internal");
        }catch(RuntimeException failure){
            if(!response.isCommitted())throw failure;
            // End without a terminal frame. The client rejects any undelivered items.
        }finally{
            if(handle!=null){
                var batch=progressive.get(handle);
                if(batch!=null)synchronized(batch){closeProgressive(handle,batch);}
            }
        }
    }

    @PostMapping("/chartData/getData/batch/poll")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public BatchHandle poll(@RequestBody BatchPoll input, HttpServletRequest request) {
        var batch = ownedBatch(input, request);
        synchronized (batch) {
            if (progressive.get(input.batchId()) != batch) throw denied();
            try {
                policy.requireCurrent(batch.snapshot);
                var page = collect(batch, input.batchId(), 750, "poll");
                if (page.done()) closeProgressive(input.batchId(), batch);
                return page;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                closeProgressive(input.batchId(), batch);
                throw DEException.of(ErrorCategory.UPSTREAM, "i18n_error_internal");
            } catch (RuntimeException failure) {
                closeProgressive(input.batchId(), batch);
                throw failure;
            }
        }
    }

    static long initialWaitMillis(String value) {
        if (value == null) return 0;
        try { return Math.max(0, Math.min(1000, Long.parseLong(value))); }
        catch (NumberFormatException invalid) { return 0; }
    }

    // Called only before publishing a new handle or under that handle's lock.
    // Final revision and live-session verification remain mandatory.
    private BatchHandle collect(ProgressiveBatch batch, String id, long waitMs, String phase)
            throws InterruptedException {
        long started = System.nanoTime();
        var output = new ArrayList<>(batch.ready);
        var datasets = new LinkedHashSet<Long>();
        var completed = batch.completed.poll();
        if (completed == null && output.isEmpty() && !batch.jobs.isEmpty()) {
            long wait = Math.max(0L, Math.min(TimeUnit.MILLISECONDS.toNanos(waitMs),
                    batch.deadline - System.nanoTime()));
            completed = batch.completed.poll(wait, TimeUnit.NANOSECONDS);
        }
        while (completed != null) {
            var job = batch.jobs.remove(completed);
            if (job != null) {
                ItemResult result;
                try { result = completed.get(); }
                catch (ExecutionException | CancellationException e) { result = failure(job.item(), ErrorCategory.INTERNAL); }
                output.add(result);
                if (result.code() == 0) datasets.add(job.datasetId());
            }
            completed = batch.completed.poll();
        }
        if (System.nanoTime() >= batch.deadline && !batch.jobs.isEmpty()) {
            for (Job job : batch.jobs.values()) output.add(failure(job.item(), ErrorCategory.UPSTREAM_TIMEOUT));
            cancelOutstanding(batch);
        }
        // Never publish a completed item against a different session or revision.
        long collected = System.nanoTime();
        // The stream verifies after serializing the frame, immediately before publication.
        if(!"stream".equals(phase))policy.requireCurrentScoped(batch.snapshot, datasets);
        long verified = System.nanoTime();
        LogUtil.info("Chart batch delivery phase=" + phase + " items=" + output.size()
                + " collect_ms=" + (collected-started)/1_000_000
                + " verify_ms=" + (verified-collected)/1_000_000);
        batch.deliveryCount++;
        if(performanceMonitor!=null && !"stream".equals(phase))performanceMonitor.batchDelivery(id,batch.reportId,batch.trace,batch.totalItems,
                output.size(),batch.jobs.size(),batch.deliveryCount,"poll".equals(phase),false,
                (collected-started)/1_000_000,(verified-collected)/1_000_000);
        batch.ready.clear();
        boolean done = batch.jobs.isEmpty();
        return new BatchHandle(true, done ? null : id, List.copyOf(output), done);
    }

    @PostMapping("/chartData/getData/batch/close")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public void close(@RequestBody BatchPoll input, HttpServletRequest request) {
        var actor = requireBatchActor(request);
        if (input == null || input.batchId() == null) return;
        var batch = progressive.get(input.batchId());
        if (batch == null) return;
        if (!actor.equals(batch.snapshot.identity())) throw denied();
        synchronized (batch) { closeProgressive(input.batchId(), batch); }
    }

    private ProgressiveBatch ownedBatch(BatchPoll input, HttpServletRequest request) {
        var actor = requireBatchActor(request);
        if (input == null || input.batchId() == null || input.batchId().length() != 36) throw denied();
        var batch = progressive.get(input.batchId());
        if (batch == null || !actor.equals(batch.snapshot.identity())) throw denied();
        return batch;
    }

    private EnterpriseIdentityContext.Identity requireBatchActor(HttpServletRequest request) {
        var actor = EnterpriseIdentityContext.requireVerifiedActor();
        if (actor.sessionId() == null || request.getHeader("X-EMBEDDED-TOKEN") != null
                || request.getHeader("X-DE-ADMIN-PROXY") != null
                || io.dataease.utils.ServletUtils.isEmbeddedRequest()) throw denied();
        return actor;
    }

    private Future<ItemResult> submitWorker(Callable<ItemResult> operation, BlockingQueue<Future<ItemResult>> completion) {
        FutureTask<ItemResult> task = new FutureTask<>(operation) {
            @Override protected void done() {
                if (completion != null) completion.add(this);
            }
        };
        synchronized (workers) {
            // Scale only with actual demand. Never exceed the previous hard limit;
            // the queue stays bounded even if several users refresh simultaneously.
            int demand = workers.getActiveCount() + workers.getQueue().size() + 1;
            int target = Math.min(MAX_WORKERS, Math.max(MIN_WORKERS, demand));
            if (target > workers.getCorePoolSize()) workers.setCorePoolSize(target);
            workers.execute(task);
        }
        return task;
    }

    private void maintainWorkers() {
        try {
            expireProgressive();
        } finally {
            synchronized (workers) {
                if (workers.getActiveCount() == 0 && workers.getQueue().isEmpty()
                        && workers.getCorePoolSize() > MIN_WORKERS) {
                    workers.setCorePoolSize(MIN_WORKERS);
                }
            }
        }
    }

    int queuedWorkerCount() { return workers.getQueue().size(); }

    private void cancelOutstanding(ProgressiveBatch batch) {
        for (Job job : batch.jobs.values()) {
            if (job.future().isDone()) continue;
            job.future().cancel(true);
            if (job.future() instanceof Runnable task) workers.remove(task);
            try { JdbcQueryCancellation.cancelOwned(batch.snapshot.identity(), job.item().requestId()); }
            catch (Exception failure) { LogUtil.warn("Chart batch cancellation unavailable"); }
        }
        batch.jobs.clear();
        workers.purge();
    }

    private void closeProgressive(String id, ProgressiveBatch batch) {
        if (!progressive.remove(id, batch)) return;
        try { cancelOutstanding(batch); }
        finally { batch.ready.clear(); admission.release(); }
    }

    private void expireProgressive() {
        for (var entry : progressive.entrySet()) {
            var batch = entry.getValue();
            if (System.nanoTime() - batch.deadline < TimeUnit.SECONDS.toNanos(10)) continue;
            synchronized (batch) { closeProgressive(entry.getKey(), batch); }
        }
    }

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
                    Future<ItemResult> future = submitWorker(() -> execute(item, snapshot, token, user, locale, readState, metadata), null);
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
            return workerFailure(item, category == null ? ErrorCategory.INTERNAL : category, locale);
        } catch (Exception e) {
            LogUtil.error("Chart batch item failed", e);
            return workerFailure(item, ErrorCategory.INTERNAL, locale);
        }
    }

    private ItemResult workerFailure(Item item, ErrorCategory category, Locale locale) {
        // 进入 catch 时 ChartBatchContext 已关闭，只在翻译错误消息时恢复请求语言。
        var previous = LocaleContextHolder.getLocaleContext();
        try {
            LocaleContextHolder.setLocale(locale);
            return failure(item, category);
        } finally {
            LocaleContextHolder.setLocaleContext(previous);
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
        finally {
            job.future().cancel(true);
            if (job.future() instanceof Runnable task) workers.remove(task);
        }
    }

    private static DEException invalid() {
        return DEException.of(ErrorCategory.VALIDATION, "i18n_error_invalid_parameter");
    }
    private static DEException denied() {
        return DEException.of(ErrorCategory.FORBIDDEN, "i18n_error_forbidden");
    }

    @PreDestroy
    public void shutdown() {
        reaper.shutdownNow();
        for (var entry : progressive.entrySet()) {
            synchronized (entry.getValue()) { closeProgressive(entry.getKey(), entry.getValue()); }
        }
        workers.shutdownNow();
    }
}
