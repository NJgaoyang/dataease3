package io.dataease.enterprise.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.dataease.extensions.datasource.dto.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class QueryResultReuseTest {
    private final EnterpriseIdentityContext.Identity owner =
            new EnterpriseIdentityContext.Identity(1L,10L,false,false,"session",true);
    private DatasourceRequest request(String sql) {
        var ds = new DatasourceSchemaDTO();
        ds.setType("StarRocks");
        ds.setId(10L);
        var request = new DatasourceRequest();
        request.setDsList(Map.of(10L,ds));
        request.setDatasource(ds);
        request.setQuery(sql);
        return request;
    }
    private Map<String,Object> result(AtomicInteger calls) {
        calls.incrementAndGet();
        return new LinkedHashMap<>(Map.of("fields", List.of(new TableField()),
                "data", Collections.singletonList(new String[]{"value"})));
    }
    @Test void cacheDoesNotShareMutableRowsOrDifferentSessionsOrRevisions() {
        var reuse = new QueryResultReuse(new ObjectMapper(), true, 3000);
        var calls = new AtomicInteger();
        EnterpriseIdentityContext.set(owner);
        try {
            try (var scope = QueryResultReuse.open(new QueryPolicyGuard.Snapshot(1,owner,null),20L,30L,40L)) {
                var first = reuse.fetch(request("select 1"), () -> result(calls));
                ((String[]) ((List<?>) first.get("data")).get(0))[0] = "changed";
                var second = reuse.fetch(request("select 1"), () -> result(calls));
                assertEquals("value", ((String[]) ((List<?>) second.get("data")).get(0))[0]);
                assertEquals(1,calls.get());
                reuse.fetch(request("select 2"), () -> result(calls));
                assertEquals(2,calls.get());
            }
            try (var scope = QueryResultReuse.open(new QueryPolicyGuard.Snapshot(2,owner,null),20L,30L,40L)) {
                reuse.fetch(request("select 1"), () -> result(calls));
                assertEquals(3,calls.get());
            }
            var other = new EnterpriseIdentityContext.Identity(1L,10L,false,false,"another",true);
            EnterpriseIdentityContext.set(other);
            try (var scope = QueryResultReuse.open(new QueryPolicyGuard.Snapshot(1,other,null),20L,30L,40L)) {
                reuse.fetch(request("select 1"), () -> result(calls));
                assertEquals(4,calls.get());
            }
        } finally { EnterpriseIdentityContext.clear(); }
    }
    @Test void localPublicationInvalidatesOnlyItsReportResultCache() {
        var reuse = new QueryResultReuse(new ObjectMapper(), true, 3000);
        var calls = new AtomicInteger();
        EnterpriseIdentityContext.set(owner);
        try {
            var before = new QueryPolicyGuard.Snapshot(7,owner,null,4,false,5);
            var after = new QueryPolicyGuard.Snapshot(8,owner,null,4,false,5);
            var sharedChanged = new QueryPolicyGuard.Snapshot(9,owner,null,4,false,6);
            for (long canvas : List.of(20L,21L)) {
                try (var scope = QueryResultReuse.open(before,canvas,30L,40L,
                        new DataPolicyRevision.CacheVersions(7,5,1))) {
                    reuse.fetch(request("select 1"), () -> result(calls));
                }
            }
            assertEquals(2,calls.get());
            try (var scope = QueryResultReuse.open(after,20L,30L,40L,
                    new DataPolicyRevision.CacheVersions(8,5,2))) {
                reuse.fetch(request("select 1"), () -> result(calls));
            }
            assertEquals(3,calls.get());
            try (var scope = QueryResultReuse.open(after,21L,30L,40L,
                    new DataPolicyRevision.CacheVersions(8,5,1))) {
                reuse.fetch(request("select 1"), () -> result(calls));
            }
            assertEquals(3,calls.get());
            // Stale capture may use its old global fallback, never a new scoped key.
            try (var scope = QueryResultReuse.open(before,20L,30L,40L,
                    new DataPolicyRevision.CacheVersions(8,5,2))) {
                reuse.fetch(request("select 1"), () -> result(calls));
            }
            assertEquals(4,calls.get());
            try (var scope = QueryResultReuse.open(sharedChanged,21L,30L,40L,
                    new DataPolicyRevision.CacheVersions(9,6,1))) {
                reuse.fetch(request("select 1"), () -> result(calls));
            }
            assertEquals(5,calls.get());
        } finally { EnterpriseIdentityContext.clear(); }
    }

    @Test void concurrentDifferentUsersAndOrganizationsCannotJoinSameFlight() throws Exception {
        var reuse = new QueryResultReuse(new ObjectMapper(), true, 3000);
        var calls = new AtomicInteger();
        var ready = new java.util.concurrent.CountDownLatch(2);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(() -> loadFor(reuse, calls, ready, owner));
            var second = pool.submit(() -> loadFor(reuse, calls, ready,
                    new EnterpriseIdentityContext.Identity(2L, 20L, false, false, "other", true)));
            assertEquals("value", first.get(5, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals("value", second.get(5, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(2, calls.get());
        } finally { pool.shutdownNow(); }
    }

    private String loadFor(QueryResultReuse reuse, AtomicInteger calls,
                           java.util.concurrent.CountDownLatch ready, EnterpriseIdentityContext.Identity identity) throws Exception {
        EnterpriseIdentityContext.set(identity);
        try (var scope = QueryResultReuse.open(new QueryPolicyGuard.Snapshot(1, identity, null), 20L, 30L, 40L)) {
            var data = reuse.fetch(request("select 1"), () -> {
                ready.countDown();
                try {
                    if (!ready.await(3, java.util.concurrent.TimeUnit.SECONDS)) throw new AssertionError("cross-scope flight");
                } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new AssertionError(e); }
                return result(calls);
            });
            return ((String[]) ((List<?>) data.get("data")).get(0))[0];
        } finally { EnterpriseIdentityContext.clear(); }
    }

    @Test void disabledAndUnscopedRequestsNeverReuseData() {
        var calls = new AtomicInteger();
        var reuse = new QueryResultReuse(new ObjectMapper(), false, 3000);
        EnterpriseIdentityContext.set(owner);
        try (var scope = QueryResultReuse.open(new QueryPolicyGuard.Snapshot(1,owner,null),20L,30L,40L)) {
            reuse.fetch(request("select 1"), () -> result(calls));
            reuse.fetch(request("select 1"), () -> result(calls));
            assertEquals(2,calls.get());
        } finally { EnterpriseIdentityContext.clear(); }
        var enabled = new QueryResultReuse(new ObjectMapper(), true, 3000);
        enabled.fetch(request("select 1"), () -> result(calls));
        enabled.fetch(request("select 1"), () -> result(calls));
        assertEquals(4,calls.get());
    }
    @Test void typedBindingsAndResourceScopesDoNotCollide() {
        var reuse = new QueryResultReuse(new ObjectMapper(), true, 3000);
        var calls = new AtomicInteger();
        EnterpriseIdentityContext.set(owner);
        try {
            try (var scope = QueryResultReuse.open(new QueryPolicyGuard.Snapshot(1,owner,null),20L,30L,40L)) {
                var a = request("select ?");
                a.setTableFieldWithValues(List.of(new TableFieldWithValue().setValue(1).setType(java.sql.Types.INTEGER)));
                var b = request("select ?");
                b.setTableFieldWithValues(List.of(new TableFieldWithValue().setValue("1").setType(java.sql.Types.VARCHAR)));
                reuse.fetch(a, () -> result(calls));
                reuse.fetch(b, () -> result(calls));
                reuse.fetch(a, () -> result(calls));
                assertEquals(2,calls.get());
            }
            try (var scope = QueryResultReuse.open(new QueryPolicyGuard.Snapshot(1,owner,null),20L,31L,40L)) {
                var a = request("select ?");
                a.setTableFieldWithValues(List.of(new TableFieldWithValue().setValue(1).setType(java.sql.Types.INTEGER)));
                reuse.fetch(a, () -> result(calls));
                assertEquals(3,calls.get());
            }
        } finally { EnterpriseIdentityContext.clear(); }
    }
    @Test void pageTagIsOnlyValidForTheSameIdentityRevisionAndInputs() {
        assertNull(QueryResultReuse.tableSummaryTag("a"));
        EnterpriseIdentityContext.set(owner);
        try {
            String tag;
            try (var scope = QueryResultReuse.open(new QueryPolicyGuard.Snapshot(1,owner,null),20L,30L,40L)) {
                tag = QueryResultReuse.tableSummaryTag("filtered", 10L);
                assertNotNull(tag);
                assertEquals(tag, QueryResultReuse.tableSummaryTag("filtered", 10L));
                assertNotEquals(tag, QueryResultReuse.tableSummaryTag("filtered", 12L));
                EnterpriseIdentityContext.clear();
                assertNull(QueryResultReuse.tableSummaryTag("filtered", 10L));
                EnterpriseIdentityContext.set(owner);
            }
            try (var scope = QueryResultReuse.open(new QueryPolicyGuard.Snapshot(2,owner,null),20L,30L,40L)) {
                assertNotEquals(tag, QueryResultReuse.tableSummaryTag("filtered", 10L));
            }
        } finally {
            EnterpriseIdentityContext.clear();
        }
    }
}
