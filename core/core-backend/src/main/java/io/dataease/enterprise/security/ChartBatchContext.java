package io.dataease.enterprise.security;

import io.dataease.permission.model.V3BaseUser;
import io.dataease.permission.util.V3UserUtil;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.web.context.request.RequestContextHolder;

import io.dataease.dao.auto.entity.CoreDatasetGroup;
import io.dataease.dao.auto.entity.CoreDatasource;
import io.dataease.dao.auto.entity.CoreDatasetTable;
import io.dataease.dao.auto.entity.CoreDatasetTableField;
import io.dataease.dao.auto.entity.DataVisualizationInfo;
import io.dataease.enterprise.domain.ResourceEntity;
import io.dataease.enterprise.domain.ResourceGrantEntity;
import io.dataease.enterprise.service.PerformanceMonitor;
import java.util.List;
import io.dataease.utils.BeanUtils;

import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletionException;
import java.sql.SQLException;
import java.util.function.Supplier;
import java.util.Objects;

/** Explicit, server-created worker context. Never share a mutable servlet request/response. */
public final class ChartBatchContext {
    private static final ThreadLocal<ChartBatchContext> CURRENT = new ThreadLocal<>();
    private static final VersionedChartCache SHARED = new VersionedChartCache();
    private static volatile boolean sharedEnabled;
    static void configureShared(boolean enabled) { sharedEnabled=enabled;SHARED.clear(); }
    private static <T> T versioned(ChartBatchContext context,String kind,Object id,Supplier<T> load,
                                   java.util.function.ToIntFunction<T> size) {
        return sharedEnabled?SHARED.read(context.snapshot,kind,id,load,size):load.get();
    }
    private final QueryPolicyGuard.Snapshot snapshot;
    private final String token;
    private final String requestId;
    private final MetadataReadState metadata;

    private ChartBatchContext(QueryPolicyGuard.Snapshot snapshot, String token, String requestId,
                              MetadataReadState metadata) {
        this.snapshot = snapshot;
        this.token = token;
        this.requestId = requestId;
        this.metadata = metadata;
    }

    /**
     * Request-local raw metadata snapshots. No JPA-managed entity is retained; the
     * private scalar-only copies are never exposed to a caller. No cached value is
     * authorization evidence. Each worker still executes all existing RBAC and policy checks.
     */
    public static final class MetadataReadState {
        private final QueryPolicyGuard.Snapshot owner;
        private final ConcurrentHashMap<Long, Optional<CoreDatasetGroup>> datasets = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<Long, Optional<CoreDatasource>> datasources = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<Long, Integer> databaseMajorVersions = new ConcurrentHashMap<>();
        private volatile java.util.Set<Long> readRoleIds;
        private final ConcurrentHashMap<Long,Optional<DataVisualizationInfo>> canvases = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<ResourceKey,Optional<ResourceEntity>> catalog = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<Long,List<CoreDatasetTableField>> checkedFields = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<Long,List<CoreDatasetTable>> datasetTables = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<Long,Optional<CoreDatasetTableField>> fieldsById = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<ResourceKey,List<ResourceGrantEntity>> grants = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String,String> starRocksSql = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<Long,ChartUnion> chartUnions = new ConcurrentHashMap<>();

        public MetadataReadState(QueryPolicyGuard.Snapshot owner) {
            this.owner = Objects.requireNonNull(owner);
        }
    }

    public static boolean active() { return CURRENT.get()!=null; }

    // Separate time inside a loader from time waiting on shared cache entries.
    // The latter also includes map bookkeeping; it is not a JVM lock profiler.
    private static <K,V> V timedLoad(ConcurrentHashMap<K,V> map,K key,java.util.function.Function<K,V> load) {
        long started=System.nanoTime();
        long[] loaderNanos={0};
        try {
            return map.computeIfAbsent(key,k->{
                long start=System.nanoTime();
                try{return load.apply(k);} finally{loaderNanos[0]=System.nanoTime()-start;}
            });
        } finally {
            PerformanceMonitor.stage("metaLoad",loaderNanos[0]);
            PerformanceMonitor.stage("metaWait",Math.max(0,System.nanoTime()-started-loaderNanos[0]));
        }
    }

    /** Reuse only the exact pre-placeholder StarRocks SQL in this authorized batch.
     * The parser still handles every distinct statement; no SQL grammar bypass. */
    public static String starRocksDialect(String sql,Supplier<String> load) {
        var current=CURRENT.get();
        if(current==null || sql==null || sql.length()>32768)return load.get();
        var cache=current.metadata.starRocksSql;
        if(cache.size()>=64&&!cache.containsKey(sql))return load.get();
        return cache.computeIfAbsent(sql,key->versioned(current,"dialect",key,load,
                value->2*(key.length()+value.length())));
    }

    public static List<ResourceGrantEntity> resourceGrants(String type,Long id,Supplier<List<ResourceGrantEntity>> load) {
        var current=CURRENT.get();
        if(current==null || id==null || type==null || "menu".equals(type)
                || !Objects.equals(current.snapshot.identity(),EnterpriseIdentityContext.verifiedActor()))return load.get();
        var key=new ResourceKey(type,id);
        var cache=current.metadata.grants;
        if(cache.size()>=256&&!cache.containsKey(key))return load.get();
        var rows=timedLoad(cache,key,k->load.get().stream().map(ChartBatchContext::copyGrant).toList());
        return rows.stream().map(ChartBatchContext::copyGrant).toList();
    }
    private static ResourceGrantEntity copyGrant(ResourceGrantEntity row) {
        return BeanUtils.copyBean(new ResourceGrantEntity(),row);
    }

    /** Only variable-free single-source chart SQL; no query parameters or mutable join DTOs.
     * The caller validates saved dataset/source authorization before every use. */
    public record ChartUnion(String sql,Long sourceId) {}
    @FunctionalInterface public interface UnionLoader { ChartUnion load() throws Exception; }
    public static ChartUnion chartUnion(Long id,UnionLoader loader) throws Exception {
        var current=CURRENT.get();
        if(current==null || id==null)return loader.load();
        var cache=current.metadata.chartUnions;
        if(cache.size()>=16&&!cache.containsKey(id))return loader.load();
        boolean[] loaded={false};
        try {
            var result=cache.computeIfAbsent(id,key->{
                loaded[0]=true;
                long start=System.nanoTime();
                try { return versioned(current,"union",key,()->{
                    try{return loader.load();}
                    catch(Exception failure){throw new CompletionException(failure);}
                },value->value.sql()==null?0:256+2*value.sql().length()); }
                finally{PerformanceMonitor.stage("unionCompile",System.nanoTime()-start);}
            });
            if(result!=null&&!loaded[0])PerformanceMonitor.counter("unionReuse",1);
            return result;
        }catch(CompletionException failure){
            if(failure.getCause() instanceof Exception ex)throw ex;
            throw failure;
        }
    }

    static int datasetWeight(CoreDatasetGroup row) {
        return VersionedChartCache.stringWeight(1024,row.getName(),row.getNodeType(),row.getType(),row.getInfo(),
                row.getUnionSql(),row.getCreateBy(),row.getUpdateBy(),row.getQrtzInstance(),row.getSyncStatus());
    }

    static int checkedFieldWeight(CoreDatasetTableField field) {
        return VersionedChartCache.stringWeight(1024,field.getOriginName(),field.getName(),field.getDescription(),
                field.getDataeaseName(),field.getFieldShortName(),field.getGroupList(),field.getOtherGroup(),
                field.getGroupType(),field.getType(),field.getDateFormat(),field.getDateFormatType(),field.getParams(),
                field.getSemanticBusinessName(),field.getSemanticDescription(),field.getSemanticAliases(),field.getSemanticValueReferences());
    }

    private static CoreDatasetGroup copyDataset(CoreDatasetGroup row) {
        return row == null ? null : BeanUtils.copyBean(new CoreDatasetGroup(), row);
    }

    private static CoreDatasource copyDatasource(CoreDatasource row) {
        return row == null ? null : BeanUtils.copyBean(new CoreDatasource(), row);
    }

    public static CoreDatasetGroup datasetMetadata(Long id, Supplier<CoreDatasetGroup> load) {
        var current = CURRENT.get();
        if (current == null || id == null || id <= 0) return load.get();
        var cache = current.metadata.datasets;
        if (cache.size() >= 128 && !cache.containsKey(id)) return copyDataset(load.get());
        return copyDataset(timedLoad(cache,id,key -> Optional.ofNullable(versioned(current,"dataset",key,
                ()->copyDataset(load.get()),ChartBatchContext::datasetWeight))).orElse(null));
    }

    public static CoreDatasource datasourceMetadata(Long id, Supplier<CoreDatasource> load) {
        var current = CURRENT.get();
        if (current == null || id == null || id <= 0) return copyDatasource(load.get());
        var cache = current.metadata.datasources;
        if (cache.size() >= 128 && !cache.containsKey(id)) return copyDatasource(load.get());
        return copyDatasource(timedLoad(cache,id,key -> Optional.ofNullable(copyDatasource(load.get()))).orElse(null));
    }

    private static DataVisualizationInfo copyCanvas(DataVisualizationInfo row) {
        return row==null?null:BeanUtils.copyBean(new DataVisualizationInfo(),row);
    }
    public static DataVisualizationInfo canvasMetadata(Long id,Supplier<DataVisualizationInfo> load) {
        var current=CURRENT.get();
        if(current==null||id==null||id<=0)return load.get();
        var cache=current.metadata.canvases;
        if(cache.size()>=8&&!cache.containsKey(id))return load.get();
        return copyCanvas(timedLoad(cache,id,key->Optional.ofNullable(copyCanvas(load.get()))).orElse(null));
    }

    private record ResourceKey(String type,Long id) {}

    private static ResourceEntity copyResource(ResourceEntity row) {
        return row==null?null:BeanUtils.copyBean(new ResourceEntity(),row);
    }

    /** Share registration facts, never the result of a permission check.
     * Every caller still checks organization, leaf, ownership and grants. */
    public static Optional<ResourceEntity> resourceMetadata(String type,Long id,Supplier<Optional<ResourceEntity>> load) {
        var current=CURRENT.get();
        if(current==null||type==null||id==null||id<=0||"menu".equals(type)
                || !Objects.equals(current.snapshot.identity(),EnterpriseIdentityContext.verifiedActor()))return load.get();
        var cache=current.metadata.catalog;
        var key=new ResourceKey(type,id);
        if(cache.size()>=256&&!cache.containsKey(key))return load.get();
        return timedLoad(cache,key,k->load.get().map(ChartBatchContext::copyResource)).map(ChartBatchContext::copyResource);
    }

    private static CoreDatasetTableField copyField(CoreDatasetTableField row) {
        return row == null ? null : BeanUtils.copyBean(new CoreDatasetTableField(),row);
    }

    private static CoreDatasetTable copyTable(CoreDatasetTable row) {
        return BeanUtils.copyBean(new CoreDatasetTable(),row);
    }

    /** Raw checked fields (no chart-specific fields or permission decisions).
     * A fresh scalar copy is handed to each caller before permission filtering. */
    public static List<CoreDatasetTableField> checkedDatasetFields(Long id, Supplier<List<CoreDatasetTableField>> load) {
        var current=CURRENT.get();
        if(current==null || id==null || id<=0) return load.get();
        var cache=current.metadata.checkedFields;
        if(cache.size()>=32 && !cache.containsKey(id)) return load.get();
        var uncached = new java.util.concurrent.atomic.AtomicReference<List<CoreDatasetTableField>>();
        var stored=timedLoad(cache,id,key->{
            return versioned(current,"checkedFields",key,()->{
                var rows=load.get();
                if(rows.size()>4096){uncached.set(rows);return null;}
                return rows.stream().map(ChartBatchContext::copyField).toList();
            },value->{
                long bytes=0;
                for(var field:value) {
                    bytes+=checkedFieldWeight(field);
                    if(bytes>256*1024)return 256*1024+1;
                }
                return (int)bytes;
            });
        });
        if(stored==null)return uncached.get();
        return stored.stream().map(ChartBatchContext::copyField).collect(java.util.stream.Collectors.toCollection(java.util.ArrayList::new));
    }

    public static List<CoreDatasetTable> datasetTables(Long id,Supplier<List<CoreDatasetTable>> load) {
        var current=CURRENT.get();
        if(current==null || id==null || id<=0)return load.get();
        var cache=current.metadata.datasetTables;
        if(cache.size()>=32 && !cache.containsKey(id))return load.get();
        var uncached = new java.util.concurrent.atomic.AtomicReference<List<CoreDatasetTable>>();
        var stored=timedLoad(cache,id,key->{
            var rows=load.get();
            if(rows.size()>128){uncached.set(rows);return null;}
            return rows.stream().map(ChartBatchContext::copyTable).toList();
        });
        if(stored==null)return uncached.get();
        return stored.stream().map(ChartBatchContext::copyTable).collect(java.util.stream.Collectors.toCollection(java.util.ArrayList::new));
    }

    public static CoreDatasetTableField fieldMetadata(Long id,Supplier<CoreDatasetTableField> load) {
        var current=CURRENT.get();
        if(current==null || id==null || id<=0)return load.get();
        var cache=current.metadata.fieldsById;
        if(cache.size()>=512 && !cache.containsKey(id))return load.get();
        return copyField(timedLoad(cache,id,key->Optional.ofNullable(copyField(load.get()))).orElse(null));
    }

    public static boolean datasetExists(Long id, java.util.function.BooleanSupplier exists, Supplier<CoreDatasetGroup> load) {
        return CURRENT.get()==null?exists.getAsBoolean():datasetMetadata(id,load)!=null;
    }

    public static java.util.Set<Long> readRoleIds(EnterpriseIdentityContext.Identity actor,
                                                     Supplier<java.util.Set<Long>> load) {
        var current=CURRENT.get();
        if(current==null || actor==null || !Objects.equals(actor,current.snapshot.identity())
                || !Objects.equals(actor,EnterpriseIdentityContext.verifiedActor()))return load.get();
        var state=current.metadata;
        var roles=state.readRoleIds;
        if(roles!=null)return roles;
        synchronized(state) {
            if(state.readRoleIds==null)state.readRoleIds=java.util.Set.copyOf(load.get());
            return state.readRoleIds;
        }
    }

    @FunctionalInterface
    public interface DatabaseVersionLoader {
        Integer load() throws SQLException;
    }

    /** Same-batch database version discovery only. No live connection, failed
     * lookup or SQL statement is retained; other batches reload their metadata. */
    public static Integer databaseMajorVersion(Long id, DatabaseVersionLoader loader) throws SQLException {
        var current = CURRENT.get();
        if (current == null || id == null || id <= 0) return loader.load();
        var versions = current.metadata.databaseMajorVersions;
        if (versions.size() >= 128 && !versions.containsKey(id)) return loader.load();
        try {
            return versions.computeIfAbsent(id, key -> {
                try { return loader.load(); }
                catch (SQLException failure) { throw new CompletionException(failure); }
            });
        } catch (CompletionException failure) {
            if (failure.getCause() instanceof SQLException sql) throw sql;
            throw failure;
        }
    }

    static ChartBatchContext current() {
        var context=CURRENT.get();
        return context!=null && context.token!=null ? context : null;
    }

    /** Foreground reads keep the servlet token, cancellation header and final scoped
     * response headers. Only the private metadata cache is installed. */
    public static Scope openRequest(QueryPolicyGuard.Snapshot snapshot) {
        if(CURRENT.get()!=null || snapshot==null || snapshot.link()!=null || snapshot.permissionsOnly()
                || snapshot.identity()==null || snapshot.identity().sessionId()==null
                || !Objects.equals(snapshot.identity(),EnterpriseIdentityContext.verifiedActor())
                || !(RequestContextHolder.getRequestAttributes() instanceof org.springframework.web.context.request.ServletRequestAttributes))
            return () -> {};
        var context=new ChartBatchContext(snapshot,null,null,new MetadataReadState(snapshot));
        CURRENT.set(context);
        return () -> {if(CURRENT.get()==context)CURRENT.remove();};
    }
    QueryPolicyGuard.Snapshot snapshot() { return snapshot; }
    String token() { return token; }
    String requestId() { return requestId; }

    public interface Scope extends AutoCloseable {
        @Override void close();
    }

    public static Scope open(QueryPolicyGuard.Snapshot snapshot, String token, String requestId,
                             V3BaseUser user, Locale locale) {
        if (snapshot == null) throw new SecurityException("Invalid chart batch worker context");
        return open(snapshot, token, requestId, user, locale, new MetadataReadState(snapshot));
    }

    public static Scope open(QueryPolicyGuard.Snapshot snapshot, String token, String requestId,
                             V3BaseUser user, Locale locale, MetadataReadState metadata) {
        if (metadata == null || metadata.owner != snapshot || CURRENT.get() != null || EnterpriseIdentityContext.get() != null
                || RequestContextHolder.getRequestAttributes() != null
                || snapshot == null || snapshot.link() != null || snapshot.permissionsOnly()
                || snapshot.identity() == null || !snapshot.identity().mfaVerified()
                || snapshot.identity().sessionId() == null || token == null || token.isBlank()
                || requestId == null || !requestId.matches("[0-9a-f]{32}")
                || user == null || !Objects.equals(user.getId(), snapshot.identity().userId())
                || !Objects.equals(user.getOid(), snapshot.identity().organizationId())) {
            throw new SecurityException("Invalid chart batch worker context");
        }
        V3UserUtil.clear();
        var previousLocale = LocaleContextHolder.getLocaleContext();
        CURRENT.set(new ChartBatchContext(snapshot, token, requestId, metadata));
        EnterpriseIdentityContext.set(snapshot.identity());
        V3UserUtil.setUid(snapshot.identity().userId());
        V3UserUtil.setUser(new V3BaseUser(user.getId(), user.getOid(), user.getAccount(), user.getName(), user.getEnable()));
        V3UserUtil.setSystemAdmin(snapshot.identity().systemAdmin());
        LocaleContextHolder.setLocale(locale);
        return () -> {
            try {
                CURRENT.remove();
                EnterpriseIdentityContext.clear();
                V3UserUtil.clear();
            } finally {
                LocaleContextHolder.setLocaleContext(previousLocale);
            }
        };
    }
}
