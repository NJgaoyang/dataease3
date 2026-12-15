package io.dataease.datasource.provider;

import io.dataease.utils.LogUtil;
import org.apache.commons.dbcp2.BasicDataSource;

import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.io.EOFException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientConnectionException;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/** Recovery is limited to failures before SQL dispatch; never replay an ambiguous statement. */
final class JdbcConnectionRecovery {
    private JdbcConnectionRecovery() {}

    static void configure(BasicDataSource pool, boolean starRocks, long maxWait, long idleCheck, long lifetime) {
        if (maxWait <= 0 || idleCheck <= 0 || lifetime <= 0)
            throw new IllegalArgumentException("JDBC pool timeouts must be positive");
        pool.setMaxWaitMillis(maxWait);
        pool.setTestOnBorrow(true);
        pool.setTestOnReturn(!starRocks);
        pool.setTestWhileIdle(true);
        pool.setFastFailValidation(true);
        pool.setTimeBetweenEvictionRunsMillis(starRocks ? idleCheck : 60000);
        if (starRocks) pool.setNumTestsPerEvictionRun(-1);
        pool.setMaxConnLifetimeMillis(lifetime);
        pool.setValidationQuery("select 1");
        pool.setValidationQueryTimeout(5);
    }

    /** Bound StarRocks idle capacity independently of the active connection limit.
     * Reuse the ordinary burst of dashboard connections without retaining all 100
     * default connections as idle, and never contradict a configured minimum. */
    static void configureStarRocksCapacity(BasicDataSource pool, int initial, int minimum, int maximum) {
        if (maximum < 1 || minimum < 0 || initial < 0 || minimum > maximum || initial > maximum)
            throw new IllegalArgumentException("Invalid StarRocks connection pool limits");
        pool.setMaxTotal(maximum);
        pool.setMinIdle(minimum);
        pool.setInitialSize(initial);
        pool.setMaxIdle(Math.min(maximum, Math.max(8, Math.max(initial, minimum))));
    }

    enum Failure { CONNECTION, TIMEOUT, CANCELLED, AUTHENTICATION, SQL, OTHER }

    static Failure category(Throwable error) {
        return classify(error, false);
    }

    private static Failure classify(Throwable error, boolean forLogging) {
        boolean connection = false, timeout = false, cancelled = false, auth = false, sql = false;
        var pending = new ArrayDeque<Throwable>();
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        if (error != null) pending.add(error);
        while (!pending.isEmpty() && seen.size() < 64) {
            Throwable next = pending.removeFirst();
            if (!seen.add(next)) continue;
            if (next instanceof SQLException ex) {
                sql = true;
                String state = ex.getSQLState();
                if (state != null) {
                    connection |= state.startsWith("08");
                    auth |= state.startsWith("28");
                    cancelled |= "57014".equals(state) || "70100".equals(state);
                    timeout |= "HYT00".equals(state) || "HYT01".equals(state);
                }
                connection |= ex instanceof SQLRecoverableException || ex instanceof SQLTransientConnectionException;
                timeout |= ex instanceof SQLTimeoutException;
                if (ex.getNextException() != null) pending.add(ex.getNextException());
            }
            timeout |= next instanceof SocketTimeoutException;
            connection |= next instanceof SocketException || next instanceof ConnectException || next instanceof EOFException;
            cancelled |= next instanceof InterruptedException || next instanceof java.util.concurrent.CancellationException;
            if (next.getCause() != null) pending.add(next.getCause());
        }
        // Cancellation always vetoes replay. For diagnostics retain any accompanying infrastructure failure.
        if (cancelled && !forLogging) return Failure.CANCELLED;
        if (auth) return Failure.AUTHENTICATION;
        if (timeout) return Failure.TIMEOUT;
        if (connection) return Failure.CONNECTION;
        if (cancelled) return Failure.CANCELLED;
        return sql ? Failure.SQL : Failure.OTHER;
    }

    static boolean isConnectionFailure(Throwable error) {
        return category(error) == Failure.CONNECTION;
    }

    static boolean requiresInvalidation(Throwable error) {
        var pending = new ArrayDeque<Throwable>();
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        if (error != null) pending.add(error);
        while (!pending.isEmpty() && seen.size() < 64) {
            Throwable next = pending.removeFirst();
            if (!seen.add(next)) continue;
            if (next instanceof SocketException || next instanceof SocketTimeoutException || next instanceof EOFException)
                return true;
            if (next instanceof SQLException ex) {
                if (ex.getSQLState() != null && ex.getSQLState().startsWith("08")) return true;
                if (ex.getNextException() != null) pending.add(ex.getNextException());
            }
            if (next.getCause() != null) pending.add(next.getCause());
        }
        return isConnectionFailure(error);
    }

    static void logFailure(Long source, String stage, Throwable error) {
        // Do not include the SQL, JDBC URL or credentials in the structured message.
        Failure failure = classify(error, true);
        if (failure == Failure.CANCELLED) {
            LogUtil.info("JDBC cancelled source={} stage={}", source, stage);
            return;
        }
        LogUtil.error("JDBC failure source=" + source + " stage=" + stage + " category=" + failure, error);
    }

    static final class DispatchState {
        private boolean dispatched;
        void markDispatched() { dispatched = true; }
    }

    @FunctionalInterface
    interface Attempt<T> {
        T run(DispatchState state) throws Exception;
    }

    static <T> T beforeDispatchRetry(Long source, Long deadline, Attempt<T> operation) throws Exception {
        var state = new DispatchState();
        try {
            return operation.run(state);
        } catch (Exception first) {
            if (state.dispatched || !isConnectionFailure(first) || Thread.currentThread().isInterrupted()
                    || deadline != null) throw first;
            LogUtil.warn("JDBC recovery source=" + source + " stage=before-dispatch attempt=2 category=CONNECTION");
            try {
                return operation.run(new DispatchState());
            } catch (Exception second) {
                if (second != first) second.addSuppressed(first);
                throw second;
            }
        }
    }

    static void closeOnFailure(AutoCloseable resource, Throwable failure) {
        if (resource == null) return;
        try { resource.close(); }
        catch (Exception closeFailure) { if (closeFailure != failure) failure.addSuppressed(closeFailure); }
    }

    /** Retain the exact pool that issued a connection, even if the schema is replaced concurrently. */
    static final class PoolLease implements AutoCloseable {
        private final BasicDataSource pool;
        private final Connection connection;
        private boolean invalidated;
        PoolLease(BasicDataSource pool, Connection connection) {
            this.pool = pool;
            this.connection = connection;
        }
        Connection connection() { return connection; }
        void invalidate(Throwable failure) {
            try {
                pool.invalidateConnection(connection);
                invalidated = true;
            } catch (Exception invalidateFailure) {
                if (invalidateFailure != failure) failure.addSuppressed(invalidateFailure);
            }
        }
        @Override public void close() throws SQLException {
            if (!invalidated) connection.close();
        }
    }
}
