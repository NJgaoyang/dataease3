package io.dataease.enterprise.security;

import io.dataease.exception.DEException;
import io.dataease.permission.model.V3BaseUser;
import io.dataease.permission.template.LinkTokenVerifier;
import io.dataease.permission.util.V3UserUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.springframework.context.support.StaticMessageSource;
import io.dataease.i18n.Translator;
import java.sql.Statement;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ChartBatchContextTest {
    @AfterEach void clear() {
        EnterpriseIdentityContext.clear();
        V3UserUtil.clear();
    }

    @Test void workerUsesOwnRequestIdAndOnlyOwningSessionCanCancel() throws Exception {
        String id = "3123456789abcdef0123456789abcdef";
        var owner = new EnterpriseIdentityContext.Identity(1L, 10L, false, false, "batch-owner", true);
        var snapshot = new QueryPolicyGuard.Snapshot(2, owner, null);
        var user = new V3BaseUser(1L,10L,"u","u",true);
        var started = new CountDownLatch(1);
        var cancelled = new CountDownLatch(1);
        var statement = mock(Statement.class);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var future = pool.submit(() -> {
                try (var scope = ChartBatchContext.open(snapshot,"token",id,user,Locale.ENGLISH);
                     var tracked = JdbcQueryCancellation.track(statement)) {
                    started.countDown();
                    assertTrue(cancelled.await(5,TimeUnit.SECONDS));
                    assertThrows(java.sql.SQLException.class,tracked::checkCancelled);
                }
                assertNull(EnterpriseIdentityContext.get());
                assertNull(V3UserUtil.getUid());
                assertNull(ChartBatchContext.current());
                return null;
            });
            try {
                assertTrue(started.await(5,TimeUnit.SECONDS));
                EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(1L,11L,false,false,"batch-owner",true));
                JdbcQueryCancellation.cancel(id);
                EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(2L,10L,false,false,"batch-owner",true));
                JdbcQueryCancellation.cancel(id);
                EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(1L,10L,false,false,"other",true));
                JdbcQueryCancellation.cancel(id);
                verify(statement,never()).cancel();
                EnterpriseIdentityContext.set(owner);
                JdbcQueryCancellation.cancel(id);
                verify(statement).cancel();
            } finally { cancelled.countDown(); }
            future.get(5,TimeUnit.SECONDS);
        }
    }

    @Test void metadataIsReusedOnlyWithinOneBatchAndConsumersReceiveCopies() {
        var actor = new EnterpriseIdentityContext.Identity(1L, 2L, false, false, "session", true);
        var snapshot = new QueryPolicyGuard.Snapshot(7, actor, null);
        var user = new V3BaseUser(1L, 2L, "u", "u", true);
        var metadata = new ChartBatchContext.MetadataReadState(snapshot);
        var group = new io.dataease.dao.auto.entity.CoreDatasetGroup();
        group.setId(42L);
        group.setName("original");
        var source = new io.dataease.dao.auto.entity.CoreDatasource();
        source.setId(11L);
        source.setConfiguration("encoded");
        var datasetReads = new java.util.concurrent.atomic.AtomicInteger();
        var datasourceReads = new java.util.concurrent.atomic.AtomicInteger();
        java.util.function.Supplier<io.dataease.dao.auto.entity.CoreDatasetGroup> loadDataset = () -> {
            datasetReads.incrementAndGet();
            return group;
        };
        java.util.function.Supplier<io.dataease.dao.auto.entity.CoreDatasource> loadSource = () -> {
            datasourceReads.incrementAndGet();
            return source;
        };
        for (int i = 1; i <= 2; i++) {
            try (var scope = ChartBatchContext.open(snapshot, "token", String.format("%032x", i),
                    user, Locale.ENGLISH, metadata)) {
                var data = ChartBatchContext.datasetMetadata(42L, loadDataset);
                var ds = ChartBatchContext.datasourceMetadata(11L, loadSource);
                assertEquals("original", data.getName());
                assertEquals("encoded", ds.getConfiguration());
                data.setName("changed");
                ds.setConfiguration("changed");
            }
        }
        assertEquals(1, datasetReads.get());
        assertEquals(1, datasourceReads.get());
        assertEquals("encoded", source.getConfiguration());
        var other = new QueryPolicyGuard.Snapshot(8, actor, null);
        assertThrows(SecurityException.class, () -> ChartBatchContext.open(other, "token",
                String.format("%032x", 3), user, Locale.ENGLISH, metadata));
        try (var scope = ChartBatchContext.open(other, "token", String.format("%032x", 3), user, Locale.ENGLISH)) {
            assertEquals("original", ChartBatchContext.datasetMetadata(42L, loadDataset).getName());
        }
        assertEquals(2, datasetReads.get());
    }

    @Test void fieldTableAndCanvasMetadataAreDetachedAndScopedToBatch() {
        var actor=new EnterpriseIdentityContext.Identity(1L,2L,false,false,"session",true);
        var snapshot=new QueryPolicyGuard.Snapshot(7,actor,null);
        var state=new ChartBatchContext.MetadataReadState(snapshot);
        var user=new V3BaseUser(1L,2L,"u","u",true);
        var field=new io.dataease.dao.auto.entity.CoreDatasetTableField();
        field.setId(12L);field.setName("field");
        var table=new io.dataease.dao.auto.entity.CoreDatasetTable();
        table.setId(34L);table.setInfo("table");
        var canvas=new io.dataease.dao.auto.entity.DataVisualizationInfo();
        canvas.setId(56L);canvas.setName("canvas");
        var reads=new java.util.concurrent.atomic.AtomicInteger();
        for(int i=1;i<=2;i++){
            try(var scope=ChartBatchContext.open(snapshot,"token",String.format("%032x",i),user,Locale.ENGLISH,state)){
                var fields=ChartBatchContext.checkedDatasetFields(42L,()->{reads.incrementAndGet();return java.util.List.of(field);});
                var one=ChartBatchContext.fieldMetadata(12L,()->{reads.incrementAndGet();return field;});
                var tables=ChartBatchContext.datasetTables(42L,()->{reads.incrementAndGet();return java.util.List.of(table);});
                var report=ChartBatchContext.canvasMetadata(56L,()->{reads.incrementAndGet();return canvas;});
                assertEquals("field",fields.getFirst().getName());
                assertEquals("field",one.getName());
                assertEquals("table",tables.getFirst().getInfo());
                assertEquals("canvas",report.getName());
                fields.getFirst().setName("changed");fields.clear();
                one.setName("changed");tables.getFirst().setInfo("changed");report.setName("changed");
            }
        }
        assertEquals(4,reads.get());
        try(var scope=ChartBatchContext.open(snapshot,"token",String.format("%032x",3),user,Locale.ENGLISH)){
            ChartBatchContext.checkedDatasetFields(42L,()->{reads.incrementAndGet();return java.util.List.of(field);});
            ChartBatchContext.fieldMetadata(12L,()->{reads.incrementAndGet();return field;});
            ChartBatchContext.datasetTables(42L,()->{reads.incrementAndGet();return java.util.List.of(table);});
            ChartBatchContext.canvasMetadata(56L,()->{reads.incrementAndGet();return canvas;});
        }
        assertEquals(8,reads.get());
        assertEquals("field",field.getName());
        assertEquals("table",table.getInfo());
        assertEquals("canvas",canvas.getName());
    }

    @Test void catalogSnapshotsAreTypedAndDoNotExposeMutableRegistrations() {
        var actor=new EnterpriseIdentityContext.Identity(1L,2L,false,false,"session",true);
        var snapshot=new QueryPolicyGuard.Snapshot(7,actor,null);
        var state=new ChartBatchContext.MetadataReadState(snapshot);
        var user=new V3BaseUser(1L,2L,"u","u",true);
        var reads=new java.util.concurrent.atomic.AtomicInteger();
        var resource=new io.dataease.enterprise.domain.ResourceEntity();
        resource.setOrganizationId(2L);resource.setResourceId(42L);resource.setResourceType("dataset");
        java.util.function.Supplier<java.util.Optional<io.dataease.enterprise.domain.ResourceEntity>> load=()->{
            reads.incrementAndGet();return java.util.Optional.of(resource);
        };
        try(var scope=ChartBatchContext.open(snapshot,"token",String.format("%032x",1),user,Locale.ENGLISH,state)){
            ChartBatchContext.resourceMetadata("dataset",42L,load).orElseThrow().setOrganizationId(99L);
            assertEquals(2L,ChartBatchContext.resourceMetadata("dataset",42L,load).orElseThrow().getOrganizationId());
            assertTrue(ChartBatchContext.resourceMetadata("datasource",42L,java.util.Optional::empty).isEmpty());
        }
        try(var scope=ChartBatchContext.open(snapshot,"token",String.format("%032x",2),user,Locale.ENGLISH,state)){
            assertEquals(2L,ChartBatchContext.resourceMetadata("dataset",42L,load).orElseThrow().getOrganizationId());
            assertEquals(1,reads.get());
        }
        try(var scope=ChartBatchContext.open(snapshot,"token",String.format("%032x",3),user,Locale.ENGLISH)){
            ChartBatchContext.resourceMetadata("dataset",42L,load);
        }
        assertEquals(2,reads.get());
    }

    @Test void dialectUnionAndGrantFactsAreReusedOnlyWithinTheirBatch() throws Exception {
        var actor=new EnterpriseIdentityContext.Identity(1L,2L,false,false,"session",true);
        var snapshot=new QueryPolicyGuard.Snapshot(7,actor,null);
        var state=new ChartBatchContext.MetadataReadState(snapshot);
        var user=new V3BaseUser(1L,2L,"u","u",true);
        var parses=new java.util.concurrent.atomic.AtomicInteger();
        var compiles=new java.util.concurrent.atomic.AtomicInteger();
        var reads=new java.util.concurrent.atomic.AtomicInteger();
        var grant=new io.dataease.enterprise.domain.ResourceGrantEntity();
        grant.setPermissionWeight(2);grant.setOrganizationId(2L);
        for(int i=1;i<=2;i++){
            try(var scope=ChartBatchContext.open(snapshot,"token",String.format("%032x",i),user,Locale.ENGLISH,state)){
                assertEquals("native",ChartBatchContext.starRocksDialect("SELECT 1",()->{parses.incrementAndGet();return "native";}));
                assertEquals("other",ChartBatchContext.starRocksDialect("SELECT 2",()->{parses.incrementAndGet();return "other";}));
                assertEquals("union",ChartBatchContext.chartUnion(4L,()->{
                    compiles.incrementAndGet();return new ChartBatchContext.ChartUnion("union",5L);
                }).sql());
                var grants=ChartBatchContext.resourceGrants("dataset",4L,()->{reads.incrementAndGet();return java.util.List.of(grant);});
                assertEquals(2,grants.getFirst().getPermissionWeight());
                grants.getFirst().setPermissionWeight(9);
            }
        }
        assertEquals(2,parses.get());assertEquals(1,compiles.get());assertEquals(1,reads.get());
        try(var scope=ChartBatchContext.open(snapshot,"token",String.format("%032x",3),user,Locale.ENGLISH)){
            assertEquals("new",ChartBatchContext.starRocksDialect("SELECT 1",()->"new"));
            assertEquals("new union",ChartBatchContext.chartUnion(4L,()->new ChartBatchContext.ChartUnion("new union",5L)).sql());
            assertTrue(ChartBatchContext.resourceGrants("dataset",4L,java.util.List::of).isEmpty());
            assertThrows(IllegalStateException.class,()->ChartBatchContext.chartUnion(7L,()->{throw new IllegalStateException("failed");}));
            assertEquals("retry",ChartBatchContext.chartUnion(7L,()->new ChartBatchContext.ChartUnion("retry",5L)).sql());
        }
        assertEquals(2,grant.getPermissionWeight());
    }

    @Test void foregroundMetadataScopeKeepsServletIdentityAndDoesNotBecomeAWorker() {
        var actor=new EnterpriseIdentityContext.Identity(1L,2L,false,false,"session",true);
        var snapshot=new QueryPolicyGuard.Snapshot(7,actor,null);
        var request=new org.springframework.mock.web.MockHttpServletRequest();
        request.addHeader(io.dataease.constant.AuthConstant.TOKEN_KEY,"foreground");
        org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
                new org.springframework.web.context.request.ServletRequestAttributes(request));
        EnterpriseIdentityContext.set(actor);
        var reads=new java.util.concurrent.atomic.AtomicInteger();
        try {
            try(var scope=ChartBatchContext.openRequest(snapshot)) {
                assertTrue(ChartBatchContext.active());
                assertNull(ChartBatchContext.current());
                assertSame(actor,EnterpriseIdentityContext.get());
                for(int i=0;i<2;i++)ChartBatchContext.datasetMetadata(42L,()->{
                    reads.incrementAndGet();return new io.dataease.dao.auto.entity.CoreDatasetGroup();
                });
                assertEquals(1,reads.get());
                try(var nested=ChartBatchContext.openRequest(snapshot)){assertTrue(ChartBatchContext.active());}
                assertTrue(ChartBatchContext.active());
            }
            assertFalse(ChartBatchContext.active());
            assertSame(actor,EnterpriseIdentityContext.get());
            try(var scope=ChartBatchContext.openRequest(snapshot)){
                ChartBatchContext.datasetMetadata(42L,()->{reads.incrementAndGet();return null;});
                assertEquals(2,reads.get());
            }
        }finally{
            EnterpriseIdentityContext.clear();
            org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        }
    }

    @Test void versionCacheChargesLargeFieldExpressionsAndDatasetUnionSql() {
        var field=new io.dataease.dao.auto.entity.CoreDatasetTableField();
        field.setParams("x".repeat(200000));
        assertTrue(ChartBatchContext.checkedFieldWeight(field)>256*1024);
        field.setParams(null);
        field.setSemanticValueReferences("x".repeat(200000));
        assertTrue(ChartBatchContext.checkedFieldWeight(field)>256*1024);
        var dataset=new io.dataease.dao.auto.entity.CoreDatasetGroup();
        dataset.setUnionSql("x".repeat(200000));
        assertTrue(ChartBatchContext.datasetWeight(dataset)>256*1024);
    }

    @Test void versionCacheClearCannotBeUndoneByAnInFlightLoader() throws Exception {
        var actor=new EnterpriseIdentityContext.Identity(1L,2L,false,false,"clear-race",true);
        var cache=new VersionedChartCache();
        var scope=new QueryPolicyGuard.Snapshot(7,actor,null);
        var started=new CountDownLatch(1);
        var released=new CountDownLatch(1);
        try(var executor=Executors.newSingleThreadExecutor()){
            var future=executor.submit(()->{
                EnterpriseIdentityContext.set(actor);
                try{
                    return cache.read(scope,"sql",42L,()->{
                        started.countDown();
                        try{if(!released.await(5,TimeUnit.SECONDS))throw new AssertionError("loader timed out");}
                        catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}
                        return "old";
                    },String::length);
                }finally{EnterpriseIdentityContext.clear();}
            });
            try{assertTrue(started.await(5,TimeUnit.SECONDS));cache.clear();}
            finally{released.countDown();}
            assertEquals("old",future.get(5,TimeUnit.SECONDS));
            EnterpriseIdentityContext.set(actor);
            assertEquals("fresh",cache.read(scope,"sql",42L,()->"fresh",String::length));
        }
    }

    @Test void crossRequestVersionCacheNeverSharesAcrossSessionsOrRevisions() {
        var actor=new EnterpriseIdentityContext.Identity(1L,2L,false,false,"s",true);
        EnterpriseIdentityContext.set(actor);
        var cache=new VersionedChartCache();
        var snapshot=new QueryPolicyGuard.Snapshot(7,actor,null);
        var reads=new java.util.concurrent.atomic.AtomicInteger();
        java.util.function.Supplier<String> load=()->"value"+reads.incrementAndGet();
        try {
            assertEquals("value1",cache.read(snapshot,"sql",42L,load,String::length));
            assertEquals("value1",cache.read(snapshot,"sql",42L,load,String::length));
            assertEquals("value2",cache.read(new QueryPolicyGuard.Snapshot(8,actor,null),"sql",42L,load,String::length));
            var other=new EnterpriseIdentityContext.Identity(1L,2L,false,false,"other",true);
            EnterpriseIdentityContext.set(other);
            assertEquals("value3",cache.read(new QueryPolicyGuard.Snapshot(7,other,null),"sql",42L,load,String::length));
            assertEquals("value4",cache.read(snapshot,"sql",42L,load,String::length));
            assertEquals("value5",cache.read(snapshot,"sql",42L,load,String::length));
        }finally{EnterpriseIdentityContext.clear();}
    }

    @Test void databaseVersionIsScopedToBatchAndFailedDiscoveryIsNotCached() throws Exception {
        var actor = new EnterpriseIdentityContext.Identity(1L, 2L, false, false, "version-session", true);
        var snapshot = new QueryPolicyGuard.Snapshot(7, actor, null);
        var user = new V3BaseUser(1L, 2L, "u", "u", true);
        var metadata = new ChartBatchContext.MetadataReadState(snapshot);
        var reads = new java.util.concurrent.atomic.AtomicInteger();
        ChartBatchContext.DatabaseVersionLoader load = () -> {
            reads.incrementAndGet();
            return 8;
        };
        for (int i = 1; i <= 2; i++) {
            try (var scope = ChartBatchContext.open(snapshot, "token", String.format("%032x", i),
                    user, Locale.ENGLISH, metadata)) {
                assertEquals(8, ChartBatchContext.databaseMajorVersion(11L, load));
            }
        }
        assertEquals(1, reads.get());
        try (var scope = ChartBatchContext.open(snapshot, "token", String.format("%032x", 3),
                user, Locale.ENGLISH)) {
            assertThrows(java.sql.SQLException.class, () -> ChartBatchContext.databaseMajorVersion(11L,
                    () -> { throw new java.sql.SQLException("connection failed"); }));
            assertEquals(8, ChartBatchContext.databaseMajorVersion(11L, load));
        }
        assertEquals(2, reads.get());
        assertEquals(8, ChartBatchContext.databaseMajorVersion(11L, load));
        assertEquals(3, reads.get());
    }

    @Test void readRoleIdsAreImmutableAndNeverSharedAcrossBatchesOrActors() {
        var actor=new EnterpriseIdentityContext.Identity(1L,2L,false,false,"session",true);
        var other=new EnterpriseIdentityContext.Identity(1L,3L,false,false,"session",true);
        var snapshot=new QueryPolicyGuard.Snapshot(7,actor,null);
        var state=new ChartBatchContext.MetadataReadState(snapshot);
        var user=new V3BaseUser(1L,2L,"u","u",true);
        var reads=new java.util.concurrent.atomic.AtomicInteger();
        java.util.function.Supplier<java.util.Set<Long>> load=()->{
            reads.incrementAndGet(); return new java.util.HashSet<>(java.util.Set.of(9L));
        };
        for(int i=1;i<=2;i++) {
            try(var scope=ChartBatchContext.open(snapshot,"token",String.format("%032x",i),user,Locale.ENGLISH,state)) {
                var roles=ChartBatchContext.readRoleIds(actor,load);
                assertEquals(java.util.Set.of(9L),roles);
                assertThrows(UnsupportedOperationException.class,()->roles.add(10L));
            }
        }
        assertEquals(1,reads.get());
        try(var scope=ChartBatchContext.open(snapshot,"token",String.format("%032x",3),user,Locale.ENGLISH,state)) {
            assertEquals(java.util.Set.of(9L),ChartBatchContext.readRoleIds(other,load));
        }
        assertEquals(2,reads.get());
        try(var scope=ChartBatchContext.open(snapshot,"token",String.format("%032x",4),user,Locale.ENGLISH)) {
            ChartBatchContext.readRoleIds(actor,load);
        }
        assertEquals(3,reads.get());
    }

    @Test void workerRechecksTokenAndGenerationWithoutSharingServletResponse() {
        new Translator().setMessageSource(new StaticMessageSource());
        var actor = new EnterpriseIdentityContext.Identity(1L,2L,false,false,"session",true);
        var snapshot = new QueryPolicyGuard.Snapshot(7, actor, null, 4, false);
        var revision = mock(DataPolicyRevision.class);
        when(revision.current()).thenReturn(7L);
        var jwt = mock(EnterpriseJwtService.class);
        var claims = new EnterpriseJwtService.Claims(1L,2L,"session",Long.MAX_VALUE,true);
        when(jwt.verify("token")).thenReturn(claims);
        var access = mock(EnterpriseAccessService.class);
        when(access.identity(claims)).thenReturn(actor);
        var guard = new QueryPolicyGuard(revision,jwt,access,mock(LinkTokenVerifier.class));
        try (var scope = ChartBatchContext.open(snapshot,"token","4123456789abcdef0123456789abcdef",
                new V3BaseUser(1L,2L,"u","u",true),Locale.ENGLISH)) {
            assertSame(snapshot,guard.capture());
            guard.requireCurrent(snapshot,42L);
            when(revision.current()).thenReturn(8L);
            assertThrows(DEException.class,()->guard.requireCurrent(snapshot,42L));
            when(revision.current()).thenReturn(7L);
            when(jwt.verify("token")).thenThrow(new SecurityException("revoked"));
            assertThrows(DEException.class,()->guard.requireCurrent(snapshot,42L));
        }
    }
}
