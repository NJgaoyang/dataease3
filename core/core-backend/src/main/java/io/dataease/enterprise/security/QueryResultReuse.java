package io.dataease.enterprise.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import io.dataease.extensions.datasource.dto.DatasourceRequest;
import io.dataease.extensions.datasource.dto.TableField;
import io.dataease.extensions.datasource.dto.TableFieldWithValue;
import io.dataease.permission.util.V3UserUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** Opt-in, same-session reuse of final, authorized, single-source StarRocks chart SQL.
 * Authorization and SQL compilation run independently for every caller. No reuse
 * across identities, revisions, charts, datasets, links, exports or preview deadlines.
 */
@Component
public class QueryResultReuse {
    private static final int MAX_FLIGHTS = 64;
    private static final int MAX_RESULT_BYTES = 512 * 1024;
    private static final int MAX_CACHE_BYTES = 16 * 1024 * 1024;
    private static final int MAX_CACHE_ENTRIES = 64;
    private static final ThreadLocal<ScopeKey> CURRENT = new ThreadLocal<>();
    private static final Set<Class<?>> SAFE_TYPES = Set.of(String.class, Boolean.class,
            Byte.class, Short.class, Integer.class, Long.class, Float.class, Double.class,
            BigInteger.class, BigDecimal.class);
    private final ObjectMapper json;
    private final boolean enabled;
    private final long ttlNanos;
    private final Object lock = new Object();
    private final Map<String, CompletableFuture<byte[]>> flights = new HashMap<>();
    private final LinkedHashMap<String, Cached> cache = new LinkedHashMap<>(16, .75f, true);
    private int cacheBytes;

    public QueryResultReuse(ObjectMapper json,
                            @Value("${dataease.query.reuse.enabled:false}") boolean enabled,
                            @Value("${dataease.query.reuse.ttl-ms:0}") long ttlMillis) {
        this.json = json;
        this.enabled = enabled;
        this.ttlNanos = TimeUnit.MILLISECONDS.toNanos(Math.max(0, Math.min(3000, ttlMillis)));
    }

    public record ScopeKey(EnterpriseIdentityContext.Identity identity, long revision,
                           long publicationRevision, boolean scoped,
                           Long sceneId, Long chartId, Long datasetId) {}
    public record Payload(List<TableField> fields, List<String[]> data) {}
    private record Cached(long stored, byte[] bytes) {}

    public interface Scope extends AutoCloseable {
        @Override void close();
    }

    public static Scope open(QueryPolicyGuard.Snapshot snapshot, Long scene, Long chart, Long dataset) {
        return open(snapshot,scene,chart,dataset,null);
    }

    public static Scope open(QueryPolicyGuard.Snapshot snapshot, Long scene, Long chart, Long dataset,
                             DataPolicyRevision.CacheVersions versions) {
        ScopeKey previous = CURRENT.get();
        var identity = snapshot.identity();
        if (snapshot.link() == null && identity != null && identity.sessionId() != null
                && identity.mfaVerified() && V3UserUtil.getLink() == null && !V3UserUtil.getProxy().isProxy()
                && scene != null && scene > 0 && chart != null && chart > 0 && dataset != null && dataset > 0) {
            boolean scoped=versions!=null && versions.global()==snapshot.revision()
                    && versions.shared()==snapshot.metadataRevision();
            CURRENT.set(new ScopeKey(identity, scoped?versions.shared():snapshot.revision(),
                    scoped?versions.publication():0L,scoped,scene,chart,dataset));
        } else CURRENT.remove();
        return () -> { if (previous == null) CURRENT.remove(); else CURRENT.set(previous); };
    }

    private static final ObjectMapper PAGE_JSON = new ObjectMapper();

    /** 仅用于核对同一个组件翻页时保留的总计，不缓存明细，不授予读取权限。 */
    public static String tableSummaryTag(Object... inputs) {
        var scope = CURRENT.get();
        if (scope == null || !Objects.equals(scope.identity(), EnterpriseIdentityContext.verifiedActor())) return null;
        try {
            var bytes = PAGE_JSON.writeValueAsBytes(List.of(scope, inputs));
            if (bytes.length > MAX_RESULT_BYTES) return null;
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception unsupported) {
            return null;
        }
    }

    public Map<String,Object> fetch(DatasourceRequest request, Supplier<Map<String,Object>> load) {
        ScopeKey scope = CURRENT.get();
        if (!enabled || scope == null || V3UserUtil.getLink() != null || V3UserUtil.getProxy().isProxy()
                || !Objects.equals(scope.identity(), EnterpriseIdentityContext.get()))
            return load.get();
        String key = key(request, scope);
        if (key == null) return load.get();
        JdbcQueryCancellation.requireNotCancelled();
        byte[] cached;
        CompletableFuture<byte[]> flight;
        boolean leader = false;
        synchronized (lock) {
            expire(System.nanoTime());
            Cached entry = cache.get(key);
            cached = entry == null ? null : entry.bytes();
            flight = flights.get(key);
            if (cached == null && flight == null && flights.size() < MAX_FLIGHTS) {
                flight = new CompletableFuture<>();
                flights.put(key, flight);
                leader = true;
            }
        }
        if (cached != null) {
            var result = decode(cached);
            JdbcQueryCancellation.requireNotCancelled();
            if (result != null) return result;
            return load.get();
        }
        if (flight == null) return load.get();
        if (!leader) {
            try {
                byte[] bytes = waitForFlight(flight);
                if (bytes != null) {
                    var result = decode(bytes);
                    JdbcQueryCancellation.requireNotCancelled();
                    if (result != null) return result;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw DEException.of(ErrorCategory.UPSTREAM, "i18n_error_internal").causedBy(e);
            } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException ignored) {
                // Leader failure/cancellation/large result must not fail an independent caller.
            }
            JdbcQueryCancellation.requireNotCancelled();
            return load.get();
        }
        try {
            var result = load.get();
            JdbcQueryCancellation.requireNotCancelled();
            byte[] bytes = encode(result);
            // Serialization can take time for large results. Do not publish a
            // canceled leader's completed payload to waiting callers or cache.
            JdbcQueryCancellation.requireNotCancelled();
            if (bytes != null && ttlNanos > 0) synchronized (lock) {
                expire(System.nanoTime());
                Cached old = cache.put(key, new Cached(System.nanoTime(), bytes));
                if (old != null) cacheBytes -= old.bytes().length;
                cacheBytes += bytes.length;
                while (cacheBytes > MAX_CACHE_BYTES || cache.size() > MAX_CACHE_ENTRIES) {
                    var iterator = cache.entrySet().iterator();
                    cacheBytes -= iterator.next().getValue().bytes().length;
                    iterator.remove();
                }
            }
            flight.complete(bytes);
            return result;
        } finally {
            flight.complete(null);
            synchronized (lock) { flights.remove(key, flight); }
        }
    }

    // Waiting for a coalesced query must not delay cancellation until the leader ends.
    // Preserve the existing total two-second wait and independent fallback semantics.
    private byte[] waitForFlight(CompletableFuture<byte[]> flight)
            throws InterruptedException, java.util.concurrent.ExecutionException,
            java.util.concurrent.TimeoutException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        for (;;) {
            JdbcQueryCancellation.requireNotCancelled();
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) throw new java.util.concurrent.TimeoutException();
            try {
                return flight.get(Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(50)), TimeUnit.NANOSECONDS);
            } catch (java.util.concurrent.TimeoutException ignored) {
                // Recheck this caller's cancellation marker before waiting again.
            }
        }
    }

    private String key(DatasourceRequest request, ScopeKey scope) {
        try {
            if (request == null || request.isPreviewData() || request.getExecutionDeadline() != null
                    || Boolean.TRUE.equals(request.getIsCross()) || request.getDsList() == null
                    || request.getDsList().size() != 1) return null;
            var source = request.getDsList().values().iterator().next();
            if (source == null || !"StarRocks".equalsIgnoreCase(source.getType())) return null;
            String sql = request.getQuery();
            if (sql == null || !sql.stripLeading().matches("(?is)^select\\s+.*")) return null;
            List<String> parameterTypes = new ArrayList<>();
            if (request.getTableFieldWithValues() != null) for (TableFieldWithValue parameter : request.getTableFieldWithValues()) {
                if (parameter == null) return null;
                Object value = parameter.getValue();
                if (value != null && !SAFE_TYPES.contains(value.getClass())) return null;
                parameterTypes.add(value == null ? "null" : value.getClass().getName());
            }
            // Digest the exact final SQL, typed bindings and complete datasource/request configuration.
            // Never log this key's input, connection secrets or SQL parameters.
            byte[] material = json.writeValueAsBytes(List.of(scope, request, parameterTypes));
            if (material.length > MAX_RESULT_BYTES) return null;
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(material));
        } catch (Exception ignored) {
            return null;
        }
    }

    private void expire(long now) {
        var iterator = cache.entrySet().iterator();
        while (iterator.hasNext()) {
            Cached entry = iterator.next().getValue();
            if (now - entry.stored() >= ttlNanos) {
                cacheBytes -= entry.bytes().length;
                iterator.remove();
            }
        }
    }

    private byte[] encode(Map<String,Object> result) {
        try {
            if (result == null || result.size() != 2 || !(result.get("fields") instanceof List<?> fields)
                    || !(result.get("data") instanceof List<?> data)) return null;
            long estimated = 256L + fields.size() * 256L;
            if (estimated > MAX_RESULT_BYTES || data.size() > 8192) return null;
            List<TableField> typedFields = new ArrayList<>();
            for (Object field : fields) {
                if (!(field instanceof TableField typed)) return null;
                typedFields.add(typed);
            }
            List<String[]> rows = new ArrayList<>();
            for (Object row : data) {
                if (!(row instanceof String[] values)) return null;
                estimated += 32L + 8L * values.length;
                for (String value : values) if (value != null) estimated += 16L + 4L * value.length();
                if (estimated > MAX_RESULT_BYTES) return null;
                rows.add(values);
            }
            byte[] bytes = json.writeValueAsBytes(new Payload(typedFields, rows));
            return bytes.length <= MAX_RESULT_BYTES ? bytes : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private Map<String,Object> decode(byte[] bytes) {
        try {
            Payload payload = json.readValue(bytes, Payload.class);
            Map<String,Object> result = new LinkedHashMap<>();
            result.put("fields", payload.fields());
            result.put("data", payload.data());
            return result;
        } catch (Exception ignored) {
            return null;
        }
    }
}
