package io.dataease.chart.server;

import io.dataease.api.chart.ChartDataApi;
import io.dataease.constant.AuthConstant;
import io.dataease.dataset.manage.PermissionManage;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.enterprise.security.QueryPolicyGuard;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.i18n.Translator;
import io.dataease.permission.model.V3BaseUser;
import io.dataease.permission.util.V3UserUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ChartBatchServerTest {
    private final ChartDataApi charts = mock(ChartDataApi.class);
    private final QueryPolicyGuard policy = mock(QueryPolicyGuard.class);
    private ChartBatchServer server;
    private final String testSession = java.util.UUID.randomUUID().toString();
    private final MockHttpServletRequest request = new MockHttpServletRequest();

    @BeforeEach void setup() {
        new Translator().setMessageSource(new StaticMessageSource());
        server = new ChartBatchServer(charts, policy, new PermissionManage(), true, 5);
        request.addHeader(AuthConstant.TOKEN_KEY, "server-test-token");
    }

    @AfterEach void cleanup() {
        server.shutdown();
        EnterpriseIdentityContext.clear();
        V3UserUtil.clear();
        RequestContextHolder.resetRequestAttributes();
    }

    private QueryPolicyGuard.Snapshot identity(long uid, long org, boolean admin) {
        var actor = new EnterpriseIdentityContext.Identity(uid, org, admin, false, testSession + "-" + uid + "-" + org, true);
        EnterpriseIdentityContext.set(actor);
        V3UserUtil.setUid(uid);
        V3UserUtil.setUser(new V3BaseUser(uid, org, "test", "test", true));
        V3UserUtil.setSystemAdmin(admin);
        var snapshot = new QueryPolicyGuard.Snapshot(5, actor, null);
        when(policy.capture()).thenReturn(snapshot);
        return snapshot;
    }

    private ChartBatchServer.Item item(int id, long dataset) {
        var chart = new ChartViewDTO();
        chart.setId((long) id);
        chart.setSceneId(99L);
        chart.setTableId(dataset);
        return new ChartBatchServer.Item(String.format("%032x", id), chart);
    }

    @Test void ndjsonStreamUsesOneResponseAndChecksEveryDelivery() throws Exception {
        var snapshot=identity(10,20,false);
        var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
        org.springframework.test.util.ReflectionTestUtils.setField(server,"streamEnabled",true);
        org.springframework.test.util.ReflectionTestUtils.setField(server,"json",mapper);
        when(charts.getData(any())).thenAnswer(invocation->invocation.getArgument(0));
        when(policy.requireStreamCurrent(eq(snapshot),anyCollection())).thenAnswer(invocation->{
            java.util.Collection<Long> datasets=invocation.getArgument(1);
            var map=new java.util.LinkedHashMap<Long,Long>();
            datasets.forEach(id->map.put(id,2L));
            return new io.dataease.enterprise.security.DataPolicyRevision.Versions(5L,3L,5L,map);
        });
        var response=new org.springframework.mock.web.MockHttpServletResponse();
        server.stream(List.of(item(1,100),item(2,200)),request,response);
        assertEquals("application/x-ndjson;charset=UTF-8",response.getContentType());
        var seen=new java.util.HashSet<String>();
        com.fasterxml.jackson.databind.JsonNode last=null;
        for(String line:response.getContentAsString().split("\n")){
            last=mapper.readTree(line);
            assertEquals("5",last.get("revision").asText());
            for(var item:last.get("items"))assertTrue(seen.add(item.get("requestId").asText()));
        }
        assertNotNull(last);assertTrue(last.get("done").asBoolean());
        assertEquals(2,seen.size());
        verify(policy,atLeastOnce()).requireStreamCurrent(eq(snapshot),anyCollection());
    }

    @Test void revokedPolicyDuringNdjsonDeliveryCannotPublishSecondFrame() throws Exception {
        var snapshot=identity(10,20,false);
        var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
        org.springframework.test.util.ReflectionTestUtils.setField(server,"streamEnabled",true);
        org.springframework.test.util.ReflectionTestUtils.setField(server,"json",mapper);
        var release=new java.util.concurrent.CountDownLatch(1);
        try {
            when(charts.getData(any())).thenAnswer(invocation->{
                ChartViewDTO chart=invocation.getArgument(0);
                if(chart.getTableId()==200L && !release.await(5,java.util.concurrent.TimeUnit.SECONDS))
                    throw new IllegalStateException("test timeout");
                return chart;
            });
            var stale=new DEException(50005,"stale").setCategory(ErrorCategory.CONFLICT);
            when(policy.requireStreamCurrent(eq(snapshot),anyCollection())).thenAnswer(invocation->{
                java.util.Collection<Long> datasets=invocation.getArgument(1);
                if(datasets.contains(200L))throw stale;
                release.countDown();
                return new io.dataease.enterprise.security.DataPolicyRevision.Versions(5L,3L,5L,java.util.Map.of(100L,2L));
            });
            var response=new org.springframework.mock.web.MockHttpServletResponse();
            server.stream(List.of(item(1,100),item(2,200)),request,response);
            var lines=response.getContentAsString().strip().split("\\n");
            assertEquals(1,lines.length);
            var first=mapper.readTree(lines[0]);
            assertFalse(first.get("done").asBoolean());
            assertEquals(item(1,100).requestId(),first.get("items").get(0).get("requestId").asText());
            verify(policy).requireStreamCurrent(eq(snapshot),eq(List.of(200L)));
        }finally{release.countDown();}
    }

    @Test void eachChartUsesTrustedWorkerIdentityAndOneDeniedItemDoesNotLeakOrBlockSibling() throws Exception {
        var snapshot = identity(10, 20, false);
        when(charts.getData(any())).thenAnswer(invocation -> {
            ChartViewDTO chart = invocation.getArgument(0);
            assertEquals(snapshot.identity(), EnterpriseIdentityContext.requireVerifiedActor());
            assertEquals(10L, V3UserUtil.getUid());
            assertEquals(20L, V3UserUtil.getUser().getOid());
            assertFalse(V3UserUtil.isSysAdmin());
            assertNull(RequestContextHolder.getRequestAttributes());
            if (chart.getTableId() == 200L)
                throw new DEException(70001, "private detail").setCategory(ErrorCategory.FORBIDDEN);
            return chart;
        });
        var response = server.batch(List.of(item(1,100), item(2,200)), request);
        assertTrue(response.available());
        assertEquals(2, response.items().size());
        assertEquals(0, response.items().get(0).code());
        assertEquals(70001, response.items().get(1).code());
        assertNull(response.items().get(1).data());
        assertNotEquals("private detail", response.items().get(1).msg());
        verify(policy).requireCurrentScoped(snapshot, Set.of(100L));
        assertEquals(snapshot.identity(), EnterpriseIdentityContext.get());
    }

    @Test void dataFailureIsLocalizedWithoutReturningPrivateDetails() throws Exception {
        identity(10, 20, false);
        var messages = new ResourceBundleMessageSource();
        messages.setBasename("i18n/core");
        messages.setFallbackToSystemLocale(false);
        var previous = LocaleContextHolder.getLocaleContext();
        new Translator().setMessageSource(messages);
        try {
            when(charts.getData(any())).thenThrow(new DEException(40001, "private detail"));
            for (var locale : List.of(Locale.SIMPLIFIED_CHINESE, Locale.TRADITIONAL_CHINESE, Locale.US, Locale.ROOT)) {
                LocaleContextHolder.setLocale(locale);
                var response = server.batch(List.of(item(1, 100)), request);
                var failure = response.items().getFirst();
                assertNotEquals(0, failure.code());
                assertNull(failure.data());
                String expected = messages.getMessage("i18n_data_error", null, locale);
                assertEquals(expected, failure.msg());
                assertTrue(expected.contains("图表") || expected.contains("圖表") || expected.contains("chart data"));
            }
        } finally {
            LocaleContextHolder.setLocaleContext(previous);
            new Translator().setMessageSource(new StaticMessageSource());
        }
    }

    @Test void differentUsersAndOrganizationsDoNotInheritAdminContext() throws Exception {
        var count = new AtomicInteger();
        when(charts.getData(any())).thenAnswer(invocation -> {
            var actor = EnterpriseIdentityContext.requireVerifiedActor();
            assertEquals(actor.userId(), V3UserUtil.getUid());
            assertEquals(actor.organizationId(), V3UserUtil.getUser().getOid());
            assertEquals(actor.systemAdmin(), V3UserUtil.isSysAdmin());
            count.incrementAndGet();
            return invocation.getArgument(0);
        });
        identity(1, 20, true);
        server.batch(List.of(item(1,100)), request);
        identity(2, 30, false);
        server.batch(List.of(item(2,200)), request);
        identity(2, 40, false);
        server.batch(List.of(item(3,300)), request);
        assertEquals(3, count.get());
    }

    @Test void finalPolicyRevisionFailureDiscardsEntireBatch() throws Exception {
        var snapshot = identity(10, 20, false);
        when(charts.getData(any())).thenAnswer(invocation -> invocation.getArgument(0));
        doThrow(new DEException(50005, "stale").setCategory(ErrorCategory.CONFLICT))
                .when(policy).requireCurrentScoped(eq(snapshot), anyCollection());
        assertThrows(DEException.class, () -> server.batch(List.of(item(1,100)), request));
    }

    @Test void closingQueuedBatchReleasesItsQueueSlotsWithoutWaitingForSlowWorkers() throws Exception {
        identity(10, 20, false);
        var entered = new java.util.concurrent.CountDownLatch(ChartBatchServer.MAX_WORKERS);
        var release = new java.util.concurrent.CountDownLatch(1);
        try {
            when(charts.getData(any())).thenAnswer(invocation -> {
                entered.countDown();
                if (!release.await(10, java.util.concurrent.TimeUnit.SECONDS))
                    throw new IllegalStateException("test timeout");
                return invocation.getArgument(0);
            });
            var running = server.start(java.util.stream.IntStream.rangeClosed(1, 8)
                    .mapToObj(id -> item(id, 100)).toList(), request);
            // A second batch supplies extra demand if workers have not yet become active.
            var queued = server.start(java.util.stream.IntStream.rangeClosed(9, 16)
                    .mapToObj(id -> item(id, 200)).toList(), request);
            assertTrue(entered.await(3, java.util.concurrent.TimeUnit.SECONDS));
            int before = server.queuedWorkerCount();
            assertTrue(before > 0);
            server.close(new ChartBatchServer.BatchPoll(queued.batchId()), request);
            // Any tasks from the closed handle still in the queue are removed immediately.
            assertTrue(server.queuedWorkerCount() < before);
            release.countDown();
            server.close(new ChartBatchServer.BatchPoll(running.batchId()), request);
        } finally { release.countDown(); }
    }

    @Test void progressiveDeliveryReturnsFastChartBeforeSlowChartInSameBatch() throws Exception {
        var snapshot = identity(10, 20, false);
        var slow = new java.util.concurrent.CountDownLatch(1);
        var fast = new java.util.concurrent.CountDownLatch(1);
        try {
            when(charts.getData(any())).thenAnswer(invocation -> {
                ChartViewDTO chart = invocation.getArgument(0);
                assertEquals(snapshot.identity(), EnterpriseIdentityContext.requireVerifiedActor());
                if (chart.getTableId() == 100L) {
                    if (!slow.await(10, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("test timeout");
                } else fast.countDown();
                return chart;
            });
            var handle = server.start(List.of(item(1,100), item(2,200)), request);
            assertFalse(handle.done());
            assertTrue(fast.await(2, java.util.concurrent.TimeUnit.SECONDS));
            var input = new ChartBatchServer.BatchPoll(handle.batchId());
            var first = server.poll(input, request);
            assertFalse(first.done());
            assertEquals(1, first.items().size());
            assertEquals(item(2,200).requestId(), first.items().getFirst().requestId());
            assertEquals(0, first.items().getFirst().code());
            verify(policy).requireCurrentScoped(snapshot, Set.of(200L));
            slow.countDown();
            var last = server.poll(input, request);
            assertTrue(last.done());
            assertEquals(1, last.items().size());
            assertEquals(item(1,100).requestId(), last.items().getFirst().requestId());
            verify(policy).requireCurrentScoped(snapshot, Set.of(100L));
            assertThrows(DEException.class, () -> server.poll(input, request));
        } finally { slow.countDown(); }
    }

    @Test void firstResponseDeliversFastChartWithoutWaitingForSlowSibling() throws Exception {
        var snapshot=identity(10,20,false);
        request.setParameter("waitMs","900");
        var slow=new java.util.concurrent.CountDownLatch(1);
        try {
            when(charts.getData(any())).thenAnswer(invocation->{
                ChartViewDTO chart=invocation.getArgument(0);
                if(chart.getTableId()==100L && !slow.await(5,java.util.concurrent.TimeUnit.SECONDS))
                    throw new IllegalStateException("slow chart timeout");
                return chart;
            });
            var first=server.start(List.of(item(1,100),item(2,200)),request);
            assertFalse(first.done());
            assertEquals(1,first.items().size());
            assertEquals(item(2,200).requestId(),first.items().getFirst().requestId());
            verify(policy).requireCurrentScoped(snapshot,Set.of(200L));
            slow.countDown();
            var last=server.poll(new ChartBatchServer.BatchPoll(first.batchId()),request);
            assertTrue(last.done());
            assertEquals(item(1,100).requestId(),last.items().getFirst().requestId());
        } finally {slow.countDown();}
    }

    @Test void completedFirstResponseNeedsNoHandleAndRejectsStaleGeneration() throws Exception {
        var snapshot=identity(10,20,false);
        request.setParameter("waitMs","1000");
        when(charts.getData(any())).thenAnswer(invocation->invocation.getArgument(0));
        for(int i=0;i<10;i++) {
            var first=server.start(List.of(item(1,100)),request);
            assertTrue(first.done());
            assertNull(first.batchId());
            assertEquals(1,first.items().size());
            assertEquals(0,first.items().getFirst().code());
        }
        doThrow(new DEException(50005,"stale").setCategory(ErrorCategory.CONFLICT))
            .when(policy).requireCurrentScoped(eq(snapshot),anyCollection());
        assertThrows(DEException.class,()->server.start(List.of(item(1,100)),request));
        assertEquals(0,ChartBatchServer.initialWaitMillis("-1"));
        assertEquals(0,ChartBatchServer.initialWaitMillis("bad"));
        assertEquals(1000,ChartBatchServer.initialWaitMillis("999999"));
    }

    @Test void progressiveHandleCannotBeUsedAcrossUsersOrOrganizations() throws Exception {
        identity(10, 20, false);
        when(charts.getData(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var handle = server.start(List.of(item(1,100)), request);
        var input = new ChartBatchServer.BatchPoll(handle.batchId());
        identity(10, 21, false);
        assertThrows(DEException.class, () -> server.poll(input, request));
        assertThrows(DEException.class, () -> server.close(input, request));
        identity(11, 20, true);
        assertThrows(DEException.class, () -> server.poll(input, request));
        identity(10, 20, false);
        var result = server.poll(input, request);
        assertTrue(result.done());
        assertEquals(0, result.items().getFirst().code());
    }

    @Test void progressiveResultIsDiscardedWhenPermissionRevisionChanges() throws Exception {
        var snapshot = identity(10,20,false);
        when(charts.getData(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var handle = server.start(List.of(item(1,100)), request);
        var input = new ChartBatchServer.BatchPoll(handle.batchId());
        doThrow(new DEException(50005,"stale").setCategory(ErrorCategory.CONFLICT))
                .when(policy).requireCurrentScoped(eq(snapshot), anyCollection());
        assertThrows(DEException.class, () -> server.poll(input, request));
        assertThrows(DEException.class, () -> server.poll(input, request));
    }

    @Test void invalidIdsDuplicateIdsAndExportAreRejectedBeforeExecution() {
        identity(10, 20, false);
        var item = item(1,100);
        assertThrows(DEException.class, () -> server.batch(List.of(item,item), request));
        assertThrows(DEException.class, () -> server.batch(List.of(new ChartBatchServer.Item("bad", item.chart())), request));
        item.chart().setIsExcelExport(true);
        assertThrows(DEException.class, () -> server.batch(List.of(item), request));
        verifyNoInteractions(charts);
    }
}
