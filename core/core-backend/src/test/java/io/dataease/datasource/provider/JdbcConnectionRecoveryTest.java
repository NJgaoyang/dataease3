package io.dataease.datasource.provider;

import io.dataease.utils.LogUtil;
import org.apache.commons.dbcp2.BasicDataSource;
import org.junit.jupiter.api.Test;

import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class JdbcConnectionRecoveryTest {
    @Test void starRocksValidatesBeforeBorrowAndScansIdleConnections() throws Exception {
        try (var pool = new BasicDataSource()) {
            JdbcConnectionRecovery.configure(pool, true, 10000, 15000, 1800000);
            assertTrue(pool.getTestOnBorrow());
            assertFalse(pool.getTestOnReturn());
            assertTrue(pool.getTestWhileIdle());
            assertTrue(pool.getFastFailValidation());
            assertEquals(-1, pool.getNumTestsPerEvictionRun());
            assertEquals(10000L, pool.getMaxWaitMillis());
            assertEquals(1800000L, pool.getMaxConnLifetimeMillis());
        }
    }

    @Test void starRocksPoolHonorsConfiguredIdleMinimumWithoutRetainingMaximum() throws Exception {
        try (var pool = new BasicDataSource()) {
            JdbcConnectionRecovery.configureStarRocksCapacity(pool, 5, 12, 100);
            assertEquals(100, pool.getMaxTotal());
            assertEquals(12, pool.getMinIdle());
            assertEquals(12, pool.getMaxIdle());
            JdbcConnectionRecovery.configureStarRocksCapacity(pool, 2, 2, 4);
            assertEquals(4, pool.getMaxIdle());
            assertThrows(IllegalArgumentException.class,
                    () -> JdbcConnectionRecovery.configureStarRocksCapacity(pool, 2, 5, 4));
        }
    }

    @Test void retriesExactlyOnceBeforeDispatch() throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        String result = JdbcConnectionRecovery.beforeDispatchRetry(1L, null, state -> {
            if (attempts.incrementAndGet() == 1) throw new SQLException("socket error", "08006", new SocketException());
            state.markDispatched();
            return "ok";
        });
        assertEquals("ok", result);
        assertEquals(2, attempts.get());
    }

    @Test void neverReplaysSqlAfterDispatch() {
        AtomicInteger attempts = new AtomicInteger();
        assertThrows(SQLException.class, () -> JdbcConnectionRecovery.beforeDispatchRetry(1L, null, state -> {
            attempts.incrementAndGet();
            state.markDispatched();
            throw new SQLException("socket error", "08006");
        }));
        assertEquals(1, attempts.get());
    }

    @Test void neverRetriesTimeoutCancellationAuthenticationOrExpiredDeadline() {
        for (SQLException error : new SQLException[] {
                new SQLTimeoutException("timeout"), new SQLException("cancelled", "57014"),
                new SQLException("denied", "28000"), new SQLException("syntax", "42000"),
                new SQLException("socket read timeout", "08006", new SocketTimeoutException())}) {
            AtomicInteger attempts = new AtomicInteger();
            assertThrows(SQLException.class, () -> JdbcConnectionRecovery.beforeDispatchRetry(1L, null, state -> {
                attempts.incrementAndGet();
                throw error;
            }));
            assertEquals(1, attempts.get());
        }
        AtomicInteger attempts = new AtomicInteger();
        assertThrows(SQLException.class, () -> JdbcConnectionRecovery.beforeDispatchRetry(1L, 0L, state -> {
            attempts.incrementAndGet();
            throw new SQLException("connection", "08006");
        }));
        assertEquals(1, attempts.get());
    }

    @Test void socketTimeoutInvalidatesButStatementTimeoutDoesNot() {
        assertTrue(JdbcConnectionRecovery.requiresInvalidation(
                new SQLException("socket timeout", "08006", new SocketTimeoutException())));
        assertFalse(JdbcConnectionRecovery.requiresInvalidation(new SQLTimeoutException("statement timeout")));
    }

    @Test void deadlineBoundPreviewDoesNotStartAnotherBorrow() {
        AtomicInteger attempts = new AtomicInteger();
        assertThrows(SQLException.class, () -> JdbcConnectionRecovery.beforeDispatchRetry(
                1L, System.currentTimeMillis() + 15000, state -> {
                    attempts.incrementAndGet();
                    throw new SQLException("connection", "08006");
                }));
        assertEquals(1, attempts.get());
    }

    @Test void secondFailureRetainsOriginalCauseAndDoesNotLoop() {
        AtomicInteger attempts = new AtomicInteger();
        SQLException second = assertThrows(SQLException.class, () -> JdbcConnectionRecovery.beforeDispatchRetry(1L, null, state -> {
            throw new SQLException("connection " + attempts.incrementAndGet(), "08006");
        }));
        assertEquals(2, attempts.get());
        assertEquals(1, second.getSuppressed().length);
    }

    @Test void invalidationUsesOriginalPoolRatherThanReturningBrokenConnection() throws Exception {
        var pool = mock(BasicDataSource.class);
        var connection = mock(Connection.class);
        try (var lease = new JdbcConnectionRecovery.PoolLease(pool, connection)) {
            lease.invalidate(new SQLException("connection", "08006"));
        }
        verify(pool).invalidateConnection(connection);
        verify(connection, never()).close();
    }

    @Test void normalLeaseClosesConnection() throws Exception {
        var pool = mock(BasicDataSource.class);
        var connection = mock(Connection.class);
        try (var lease = new JdbcConnectionRecovery.PoolLease(pool, connection)) {
            assertSame(connection, lease.connection());
        }
        verify(connection).close();
        verifyNoInteractions(pool);
    }

    @Test
    void cancelledReadsLogOnceWithoutDowngradingFailuresOrAllowingReplay() {
        var cancelled = new SQLException("cancelled", "57014");
        var wrapped = new RuntimeException(cancelled);
        var timeout = new SQLTimeoutException("deadline", "HYT00", cancelled);
        var disconnected = new SQLException("connection", "08006", cancelled);
        try (var logs = mockStatic(LogUtil.class)) {
            JdbcConnectionRecovery.logFailure(1L, "query", wrapped);
            logs.verify(() -> LogUtil.info("JDBC cancelled source={} stage={}", 1L, "query"));
            JdbcConnectionRecovery.logFailure(1L, "query", timeout);
            logs.verify(() -> LogUtil.error("JDBC failure source=1 stage=query category=TIMEOUT", timeout));
            JdbcConnectionRecovery.logFailure(1L, "query", disconnected);
            logs.verify(() -> LogUtil.error("JDBC failure source=1 stage=query category=CONNECTION", disconnected));
            logs.verifyNoMoreInteractions();
        }
        assertFalse(JdbcConnectionRecovery.isConnectionFailure(disconnected));
        assertTrue(JdbcConnectionRecovery.requiresInvalidation(disconnected));
    }
}
