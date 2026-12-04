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
}
