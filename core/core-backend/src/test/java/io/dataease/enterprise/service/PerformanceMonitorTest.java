package io.dataease.enterprise.service;

import io.dataease.enterprise.security.EnterpriseAccessService;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.exception.DEException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doAnswer;

class PerformanceMonitorTest {
    private static final String TRACE="1234567890abcdef1234567890abcdef";
    private static PerformanceMonitor.Search search(String kind,String keyword,String trace,Long report,Long user,Long org) {
        return new PerformanceMonitor.Search(kind,null,null,keyword,null,null,trace,report,user,org,1,20);
    }
    @Test void persistsActualSqlAndReportAndRestrictsSearchToSystemAdministrator() {
        var ds=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1","sa","");
        var jdbc=new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE core_resource(resource_id BIGINT,resource_type VARCHAR(32),name VARCHAR(255))");
        jdbc.execute("CREATE TABLE core_user(id BIGINT,name VARCHAR(128))");
        jdbc.execute("CREATE TABLE core_org(id BIGINT,name VARCHAR(128))");
        jdbc.update("INSERT INTO core_resource VALUES(?,?,?)",100L,"panel","Sales report");
        jdbc.update("INSERT INTO core_resource VALUES(?,?,?)",300L,"datasource","StarRocks");
        jdbc.update("INSERT INTO core_user VALUES(?,?)",1L,"Admin");
        jdbc.update("INSERT INTO core_org VALUES(?,?)",10L,"Operations");
        var previous=(org.springframework.context.MessageSource)org.springframework.test.util.ReflectionTestUtils.getField(io.dataease.i18n.Translator.class,"messageSource");
        new io.dataease.i18n.Translator().setMessageSource(new org.springframework.context.support.StaticMessageSource());
        var access=mock(EnterpriseAccessService.class);
        doAnswer(invocation -> {
            if (!EnterpriseIdentityContext.requireVerifiedActor().systemAdmin())
                throw DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN,"i18n_error_forbidden");
            return null;
        }).when(access).requireSystemAdmin();
        var monitor=new PerformanceMonitor(jdbc,access);
        monitor.run(null);
        // Upgrade a pre-existing v1 monitoring table without deleting history.
        jdbc.execute("ALTER TABLE core_performance_event DROP COLUMN query_id");
        jdbc.execute("ALTER TABLE core_performance_event DROP COLUMN timing_json");
        monitor.run(null);
        try {
            EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(1L,10L,true,false,"test",true));
            monitor.report(100L,TRACE,1200,true);
            try(var scope=PerformanceMonitor.open(100L,200L,TRACE,"ab".repeat(16))) {
                PerformanceMonitor.stage("auth",12_000_000);
                PerformanceMonitor.stage("compile",25_000_000);
                monitor.sql(300L,"SELECT * FROM sales WHERE id=?",25L,2L,20L,3L,5L,true);
                monitor.sql(300L,"SELECT "+"a".repeat(9000),30L,2L,20L,8L,null,false);
                monitor.chartServer(100L,true);
            }
            monitor.sql(300L,"SELECT 1",5L,0L,5L,0L,1L,true);
            monitor.client(new PerformanceMonitor.ClientEvent("CHART_CLIENT",100L,200L,TRACE,"ab".repeat(16),180L,true,java.util.Map.of("queue",20L,"render",40L)));
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM core_performance_event",Integer.class));
            monitor.flush();
            assertEquals(2, monitor.search(search("SQL", "ab".repeat(16), null, null, null, null)).total());
            jdbc.execute("CREATE TABLE de_standalone_version(installed_rank INT, version VARCHAR(50), success BOOLEAN)");
            jdbc.update("INSERT INTO de_standalone_version VALUES(1, '1.0', true), (2, '2.0', true)");
            assertEquals("2.0", monitor.runtimeInfo().migration());
            var report=monitor.search(search("REPORT","Sales",null,null,null,null));
            assertTrue(report.available());
            assertEquals(1,report.total());
            assertEquals(1200,report.records().getFirst().elapsedMs());
            var related=monitor.search(search("SQL",null,TRACE,100L,1L,10L));
            assertEquals(2,related.total());
            assertEquals(1,related.records().stream().filter(PerformanceMonitor.Row::truncated).count());
            assertTrue(related.records().stream().anyMatch(r->"SELECT * FROM sales WHERE id=?".equals(r.sql())&&r.executeMs()==20));
            assertEquals(0,monitor.search(search("SQL",null,TRACE,100L,2L,10L)).total());
            assertEquals(3,monitor.search(search("SQL",null,null,null,null,null)).total());
            monitor.batchDelivery("ab".repeat(16),100L,TRACE,2,1,1,1,false,20L,5L);
            monitor.batchDelivery("ab".repeat(16),100L,TRACE,2,1,0,2,true,10L,3L);
            monitor.canvasServer(100L,TRACE,70L,java.util.Map.of("canvasAuth",20L,"canvasCharts",40L));
            monitor.flush();
            var batch=monitor.search(search("BATCH",null,TRACE,100L,1L,10L));
            assertEquals(2,batch.total());
            assertTrue(batch.records().stream().anyMatch(r->r.timingJson().contains("\"httpCount\":2")));
            assertEquals(1,monitor.search(search("CANVAS",null,TRACE,100L,1L,10L)).total());
            var server=monitor.search(new PerformanceMonitor.Search("CHART_SERVER",null,null,null,null,null,TRACE,100L,1L,10L,1,20,"ab".repeat(16)));
            assertEquals(1,server.total());
            assertTrue(server.records().getFirst().timingJson().contains("\"compile\":25"));
            assertEquals(1,monitor.search(search("CHART_CLIENT",null,TRACE,100L,1L,10L)).total());
            assertEquals(0,monitor.search(new PerformanceMonitor.Search("SQL",null,null,null,null,null,TRACE,100L,1L,10L,1,20,"cd".repeat(16))).total());
            assertFalse(PerformanceMonitor.validStages(java.util.Map.of("injected",1L)));
            assertFalse(PerformanceMonitor.validStages(java.util.Map.of("render",-1L)));
            EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(2L,10L,false,true,"org",true));
            assertThrows(DEException.class, monitor::runtimeInfo);
            assertThrows(DEException.class,()->monitor.search(search("SQL",null,null,null,null,null)));
        } finally {
            EnterpriseIdentityContext.clear();
            new io.dataease.i18n.Translator().setMessageSource(previous);
        }
    }
    @Test void poolSnapshotDoesNotBorrowConnection() throws Exception {
        var jdbc=mock(JdbcTemplate.class);
        var pool=mock(com.zaxxer.hikari.HikariDataSource.class);
        var stats=mock(com.zaxxer.hikari.HikariPoolMXBean.class);
        org.mockito.Mockito.when(jdbc.getDataSource()).thenReturn(pool);
        org.mockito.Mockito.when(pool.getHikariPoolMXBean()).thenReturn(stats);
        org.mockito.Mockito.when(pool.getMaximumPoolSize()).thenReturn(10);
        org.mockito.Mockito.when(stats.getActiveConnections()).thenReturn(3);
        org.mockito.Mockito.when(stats.getIdleConnections()).thenReturn(4);
        org.mockito.Mockito.when(stats.getTotalConnections()).thenReturn(7);
        org.mockito.Mockito.when(stats.getThreadsAwaitingConnection()).thenReturn(2);
        var monitor=new PerformanceMonitor(jdbc,mock(EnterpriseAccessService.class));
        var result=monitor.search(search("REPORT",null,null,null,null,null));
        assertEquals(new PerformanceMonitor.PoolSnapshot(3,4,7,2,10),result.metadataPool());
        org.mockito.Mockito.verify(pool,org.mockito.Mockito.never()).getConnection();
    }

    @Test
    void flushCatchesUpInBoundedBatchesAndStopsOnWriteFailure() {
        var jdbc = mock(JdbcTemplate.class);
        var monitor = new PerformanceMonitor(jdbc, mock(EnterpriseAccessService.class));
        org.springframework.test.util.ReflectionTestUtils.setField(monitor, "ready", true);
        var batches = new java.util.ArrayList<Integer>();
        doAnswer(call -> {
            java.util.List<?> values = call.getArgument(1);
            batches.add(values.size());
            if (batches.size() == 5) throw new IllegalStateException("write failed");
            return new int[values.size()];
        }).when(jdbc).batchUpdate(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyList());
        var previous = EnterpriseIdentityContext.get();
        try {
            EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(1L, 10L, true, false, "test", true));
            for (int i = 0; i < 800; i++) monitor.report(100L, TRACE, 50L, true);
            monitor.flush();
            assertEquals(java.util.List.of(128, 128, 128, 128), batches);
            monitor.flush();
            assertEquals(5, batches.size());
            monitor.flush();
            assertEquals(java.util.List.of(128, 128, 128, 128, 128, 128, 32), batches);
            var dropped = (java.util.concurrent.atomic.AtomicLong) org.springframework.test.util.ReflectionTestUtils
                    .getField(monitor, "dropped");
            assertEquals(128L, dropped.get());
        } finally {
            if (previous == null) EnterpriseIdentityContext.clear();
            else EnterpriseIdentityContext.set(previous);
        }
    }

    @Test void retentionBacklogContinuesOnNextFlushWithoutWaitingOneMinute() {
        var jdbc = mock(JdbcTemplate.class);
        var monitor = new PerformanceMonitor(jdbc, mock(EnterpriseAccessService.class));
        org.springframework.test.util.ReflectionTestUtils.setField(monitor, "ready", true);
        String deletion = "DELETE FROM core_performance_event WHERE created_at < ? LIMIT 1000";
        org.mockito.Mockito.when(jdbc.update(org.mockito.ArgumentMatchers.eq(deletion),
                org.mockito.ArgumentMatchers.anyLong())).thenReturn(1000, 17);
        monitor.flush();
        monitor.flush();
        monitor.flush();
        org.mockito.Mockito.verify(jdbc, org.mockito.Mockito.times(2)).update(
                org.mockito.ArgumentMatchers.eq(deletion), org.mockito.ArgumentMatchers.anyLong());
    }

    @Test void scopeRestoresNestedContextAndRejectsInvalidTrace() {
        assertTrue(PerformanceMonitor.validTrace(TRACE));
        assertFalse(PerformanceMonitor.validTrace("not-a-trace"));
        assertFalse(PerformanceMonitor.validTrace(null));
        try(var outer=PerformanceMonitor.open(1L,2L,TRACE);
            var inner=PerformanceMonitor.open(3L,4L,"bad")) {
            assertNotNull(inner);
        }
    }
}
