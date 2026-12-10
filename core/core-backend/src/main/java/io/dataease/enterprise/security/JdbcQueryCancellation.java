package io.dataease.enterprise.security;

import io.dataease.permission.util.V3UserUtil;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Best-effort JDBC cancellation scoped to authenticated query requests.
 * A bounded, expiring cancellation marker also covers aborts arriving before
 * pool acquisition or between consecutive statements of the same HTTP request.
 */
public final class JdbcQueryCancellation {
    private JdbcQueryCancellation() {}
    private static final int LIMIT = 2048;
    private static final long MARKER_TTL = TimeUnit.MINUTES.toNanos(2);
    private static final Object LOCK = new Object();
    private static final Map<Key,Entry> ACTIVE = new HashMap<>();
    private static final LinkedHashMap<Key,Long> CANCELLED = new LinkedHashMap<>();
    private record Key(Long user, Long org, String session, String request) {}
    private static Key key(String id) {
        if (V3UserUtil.getLink() != null || V3UserUtil.getProxy().isProxy()) return null;
        return key(EnterpriseIdentityContext.get(), id);
    }

    private static Key key(EnterpriseIdentityContext.Identity actor, String id) {
        if (actor == null || actor.userId() == null || actor.organizationId() == null
                || actor.sessionId() == null || !actor.mfaVerified()
                || id == null || !id.matches("[0-9a-f]{32}")) return null;
        return new Key(actor.userId(), actor.organizationId(), actor.sessionId(), id);
    }

    private static String currentRequestId() {
        var batch = ChartBatchContext.current();
        if (batch != null) return batch.requestId();
        var attrs = RequestContextHolder.getRequestAttributes();
        return attrs instanceof ServletRequestAttributes http
                ? http.getRequest().getHeader("X-DE-Request-ID") : null;
    }

    private static void expireMarkers(long now) {
        CANCELLED.entrySet().removeIf(entry -> now - entry.getValue() >= MARKER_TTL);
    }

    private static SQLException cancelled() {
        return new SQLException("Query cancelled", "57014");
    }

    public static Registration track(Statement statement) throws SQLException {
        Key key = key(currentRequestId());
        if (key == null) return () -> {};
        Entry entry = new Entry(statement);
        synchronized (LOCK) {
            expireMarkers(System.nanoTime());
            if (CANCELLED.containsKey(key)) throw cancelled();
            if (ACTIVE.size() >= LIMIT) throw new SQLException("Too many active queries");
            if (ACTIVE.putIfAbsent(key, entry) != null) throw new SQLException("Duplicate active query request");
        }
        return new Registration() {
            @Override public void checkCancelled() throws SQLException {
                if (entry.cancelled) throw cancelled();
            }
            @Override public void close() {
                synchronized (entry) {
                    if (entry.closed) return;
                    entry.closed = true;
                    synchronized (LOCK) {
                        ACTIVE.remove(key, entry);
                    }
                }
            }
        };
    }

    /** Cached/coalesced reads may not register their own JDBC statement. */
    public static void requireNotCancelled() {
        Key key = key(currentRequestId());
        if (key == null) return;
        synchronized (LOCK) {
            expireMarkers(System.nanoTime());
            if (CANCELLED.containsKey(key)) {
                throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.UPSTREAM,
                        "i18n_error_internal").causedBy(cancelled());
            }
        }
    }

    public static void cancel(String id) throws SQLException {
        cancel(key(id));
    }

    /** Internal scheduler cleanup only; actor is captured by the authenticated batch coordinator. */
    public static void cancelOwned(EnterpriseIdentityContext.Identity actor, String id) throws SQLException {
        cancel(key(actor, id));
    }

    private static void cancel(Key key) throws SQLException {
        if (key == null) return;
        Entry entry;
        synchronized (LOCK) {
            long now = System.nanoTime();
            expireMarkers(now);
            CANCELLED.remove(key);
            CANCELLED.put(key, now);
            while (CANCELLED.size() > LIMIT) {
                CANCELLED.remove(CANCELLED.keySet().iterator().next());
            }
            entry = ACTIVE.get(key);
            // The logical cancellation remains recorded even when the driver has
            // already completed the query. Do not cancel the same statement twice.
            if (entry != null && entry.cancelled) return;
            if (entry != null) entry.cancelled = true;
        }
        // Never hold the global registry lock while calling a JDBC driver.
        if (entry != null) synchronized (entry) {
            if (!entry.closed) {
                try { entry.statement.cancel(); }
                catch (SQLException failure) {
                    // MySQL-compatible drivers report 1094 when the query/thread
                    // completed before KILL reached the server. Other failures
                    // remain visible to the caller; the logical marker stays set.
                    if (failure.getErrorCode()!=1094 || !"HY000".equals(failure.getSQLState())) throw failure;
                }
            }
        }
    }

    private static final class Entry {
        final Statement statement;
        volatile boolean cancelled;
        boolean closed;
        Entry(Statement statement) { this.statement = statement; }
    }

    @FunctionalInterface
    public interface Registration extends AutoCloseable {
        default void checkCancelled() throws SQLException {}
        @Override void close();
    }
}
