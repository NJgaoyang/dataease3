package io.dataease.enterprise.service;

import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.enterprise.security.EnterpriseAccessService;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import java.time.*;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicLong;

/** Best-effort bounded telemetry: never wait for metadata writes on the query thread. */
@Service
@Order(25)
public class PerformanceMonitor implements ApplicationRunner {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(PerformanceMonitor.class);
    private static final ThreadLocal<Context> CURRENT = new ThreadLocal<>();
    private static final int SQL_LIMIT = 8192;
    private static final int BATCH_SIZE = 128;
    private static final int MAX_BATCHES_PER_FLUSH = 4;
    private static final long BOOT_NANOS=System.nanoTime();
    private static final AtomicLong CHART_SEQUENCE=new AtomicLong();
    private final JdbcTemplate jdbc;
    private final EnterpriseAccessService access;
    private final ArrayBlockingQueue<Event> queue = new ArrayBlockingQueue<>(1024);
    private final AtomicLong dropped = new AtomicLong();
    private volatile boolean ready;
    private long nextCleanup;
    private long nextPoolSample;

    public PerformanceMonitor(JdbcTemplate jdbc, EnterpriseAccessService access) {
        this.jdbc = jdbc; this.access = access;
    }

    public record Context(Long report, Long chart, String trace, String queryId, Map<String,Long> stages) {}
    public interface Scope extends AutoCloseable { @Override void close(); }
    public static Scope open(Long report, Long chart, String trace) {
        return open(report,chart,trace,null);
    }
    public static Scope open(Long report, Long chart, String trace, String queryId) {
        Context prior = CURRENT.get();
        CURRENT.set(new Context(report, chart, validTrace(trace) ? trace : null,
                validTrace(queryId) ? queryId : null,new LinkedHashMap<>()));
        if(chart!=null){
            long sequence=CHART_SEQUENCE.incrementAndGet();
            counter("processAge",Math.min(600000,(System.nanoTime()-BOOT_NANOS)/1_000_000));
            counter("querySequence",Math.min(600000,sequence));
            counter("earlyQuery",sequence<=20?1:0);
        }
        return () -> { if (prior == null) CURRENT.remove(); else CURRENT.set(prior); };
    }
    public static boolean validTrace(String trace) {
        return trace != null && trace.matches("[0-9a-f]{32}");
    }

    record Event(String id, String kind, long at, Long uid, Long oid, Long report,
                 Long chart, Long source, String trace, String sql, boolean truncated,
                 long elapsed, Long pool, Long execute, Long read, Long rows, boolean success,
                 String queryId, String timingJson) {
        Event(String id,String kind,long at,Long uid,Long oid,Long report,Long chart,Long source,
              String trace,String sql,boolean truncated,long elapsed,Long pool,Long execute,Long read,Long rows,boolean success) {
            this(id,kind,at,uid,oid,report,chart,source,trace,sql,truncated,elapsed,pool,execute,read,rows,success,null,null);
        }
    }

    private static final Set<String> STAGES = Set.of("auth","calculate","encode","recheck","metadata",
            "policy","filter","compile","provider","result","viewport","prepare","queue","response",
            "decode","render","paint","charts","failed","pending","server","responseOther","finalSql","fetch","postProcess",
            "tableBuild","pageSql","pageFetch","countSql","countFetch","tablePost","tableExtras","countSkipped",
            "dialect","metaLoad","metaWait","unionCompile","unionReuse",
            "canvasResponse","canvasDecode","canvasAdapt","canvasInstall","countMerged","sqlCount","poolActive","poolIdle","poolTotal","poolWaiting","poolMaximum",
            "httpCount","batchItems","batchDelivered","batchRemaining","collect","verify","poll",
            "canvasAuth","canvasRead","canvasCharts","canvasDecorate","canvasRecheck","countOnly","countDeferred",
            "versionCacheHit","processAge","querySequence","earlyQuery","longTasks","longTaskMs","longTaskMax","streamFrame");
    public static boolean validStages(Map<String,Long> stages) {
        return stages!=null && stages.size()<=STAGES.size() && stages.entrySet().stream().allMatch(e->
                e.getKey()!=null && STAGES.contains(e.getKey()) && e.getValue()!=null && e.getValue()>=0 && e.getValue()<=600000);
    }
    private static String timingJson(Map<String,Long> stages) {
        var json=new StringJoiner(",","{","}");
        stages.forEach((key,value)->json.add("\""+key+"\":"+value));
        return json.toString();
    }
    public static void stage(String name,long nanos) {
        var scope=CURRENT.get();
        if(scope!=null && STAGES.contains(name)) {
            long ms=Math.max(0,nanos/1_000_000);
            if(Set.of("finalSql","fetch","postProcess","dialect","metaLoad","metaWait").contains(name))scope.stages().merge(name,ms,Long::sum);
            else scope.stages().put(name,ms);
        }
    }
    public static void counter(String name,long value) {
        var scope=CURRENT.get();
        if(scope!=null && STAGES.contains(name)) scope.stages().merge(name,value,Long::sum);
    }
    public void chartServer(long elapsed,boolean success) {
        var scope=CURRENT.get();
        if(scope==null || scope.chart()==null || scope.report()==null || !ready) return;
        try {
            var actor=EnterpriseIdentityContext.verifiedActor();
            if(actor==null)return;
            offer(new Event(UUID.randomUUID().toString(),"CHART_SERVER",System.currentTimeMillis(),
                    actor.userId(),actor.organizationId(),scope.report(),scope.chart(),null,scope.trace(),
                    null,false,elapsed,null,null,null,null,success,scope.queryId(),timingJson(scope.stages())));
        }catch(RuntimeException ignored){dropped.incrementAndGet();}
    }
    public record ClientEvent(String kind,Long reportId,Long chartId,String trace,String queryId,
                              long elapsedMs,boolean success,Map<String,Long> stages) {}
    public void client(ClientEvent event) {
        var actor=EnterpriseIdentityContext.requireVerifiedActor();
        offer(new Event(UUID.randomUUID().toString(),event.kind(),System.currentTimeMillis(),
                actor.userId(),actor.organizationId(),event.reportId(),event.chartId(),null,event.trace(),
                null,false,event.elapsedMs(),null,null,null,null,event.success(),event.queryId(),timingJson(event.stages())));
    }

    @org.springframework.beans.factory.annotation.Value("${dataease.version:unknown}")
    private String backendVersion;
    private final Properties release = new Properties();

    public record RuntimeInfo(String backend, String commit, String built, String worktree,
                              String artifact, String migration, long uptime) {}

    public RuntimeInfo runtimeInfo() {
        access.requireSystemAdmin();
        var migration = jdbc.query("SELECT version, success FROM de_standalone_version ORDER BY installed_rank DESC LIMIT 1",
                (rs, i) -> rs.getString(1) + (rs.getBoolean(2) ? "" : " (failed)"));
        return new RuntimeInfo(backendVersion, release.getProperty("commit"), release.getProperty("built"),
                release.getProperty("worktree"), release.getProperty("backend"),
                migration.isEmpty() ? null : migration.getFirst(), java.lang.management.ManagementFactory.getRuntimeMXBean().getUptime());
    }

    private void readRelease() {
        String home = System.getProperty("dataease.home");
        if (home == null || home.isBlank()) return;
        var file = java.nio.file.Path.of(home, "SOURCE-REVISION");
        if (!java.nio.file.Files.isRegularFile(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return;
        try (var stream = java.nio.file.Files.newInputStream(file)) {
            release.load(stream);
        } catch (java.io.IOException | IllegalArgumentException failure) {
            release.clear();
            LOG.warn("Could not read SOURCE-REVISION");
        }
    }

    @Override public void run(ApplicationArguments args) {
        readRelease();
        ready = false;
        try {
            jdbc.execute("""
                CREATE TABLE IF NOT EXISTS core_performance_event (
                  id VARCHAR(36) PRIMARY KEY, kind VARCHAR(12) NOT NULL,
                  created_at BIGINT NOT NULL, user_id BIGINT NOT NULL, org_id BIGINT NOT NULL,
                  report_id BIGINT NULL, chart_id BIGINT NULL, source_id BIGINT NULL,
                  trace_id VARCHAR(32) NULL, sql_text TEXT NULL, truncated BOOLEAN NOT NULL,
                  query_id VARCHAR(32) NULL, timing_json TEXT NULL,
                  elapsed_ms BIGINT NOT NULL, pool_ms BIGINT NULL, execute_ms BIGINT NULL,
                  read_ms BIGINT NULL, row_count BIGINT NULL, success BOOLEAN NOT NULL,
                  INDEX idx_perf_time (kind,created_at), INDEX idx_perf_report (report_id,created_at),
                  INDEX idx_perf_trace (trace_id,report_id,user_id,org_id), INDEX idx_perf_expiry (created_at)
                )
                """);
            // Upgrade existing standalone installations without altering old records.
            ensureColumn("query_id","VARCHAR(32) NULL");
            ensureColumn("timing_json","TEXT NULL");
            ready = true;
        } catch (RuntimeException failure) {
            LOG.warn("Performance monitoring unavailable: {}", failure.getClass().getSimpleName());
        }
    }

    private void ensureColumn(String name,String definition) {
        Boolean exists=jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Boolean>) connection -> {
            try(var statement=connection.createStatement();
                var result=statement.executeQuery("SELECT * FROM core_performance_event WHERE 1=0")) {
                var metadata=result.getMetaData();
                for(int i=1;i<=metadata.getColumnCount();i++)
                    if(name.equalsIgnoreCase(metadata.getColumnName(i)))return true;
                return false;
            }
        });
        if(!Boolean.TRUE.equals(exists))jdbc.execute("ALTER TABLE core_performance_event ADD COLUMN "+name+" "+definition);
    }

    private void offer(Event event) {
        if (!ready || !queue.offer(event)) dropped.incrementAndGet();
    }

    public void report(Long id, String trace, long duration, boolean success) {
        var actor = EnterpriseIdentityContext.requireVerifiedActor();
        offer(new Event(UUID.randomUUID().toString(),"REPORT",System.currentTimeMillis(),
                actor.userId(),actor.organizationId(),id,null,null,trace,null,false,
                duration,null,null,null,null,success));
    }

    public void sql(Long source, String sql, long duration, Long pool, Long execute, Long read,
                    Long rows, boolean success) {
        if (!ready || sql == null) return;
        // The SQL actually submitted by the query provider; never capture bound values,
        // JDBC URLs, connection properties, or result contents.
        try {
            var actor = EnterpriseIdentityContext.verifiedActor();
            if (actor == null) return;
            var scope = CURRENT.get();
            counter("sqlCount",1);
            boolean truncated = sql.length() > SQL_LIMIT;
            offer(new Event(UUID.randomUUID().toString(),"SQL",System.currentTimeMillis(),
                    actor.userId(),actor.organizationId(),scope == null ? null : scope.report(),
                    scope == null ? null : scope.chart(),source,scope == null ? null : scope.trace(),
                    truncated ? sql.substring(0,SQL_LIMIT) : sql,truncated,
                    Math.max(0,duration),pool,execute,read,rows,success,scope==null?null:scope.queryId(),null));
        } catch (RuntimeException ignored) {
            dropped.incrementAndGet();
        }
    }

    public void batchDelivery(String id,Long report,String trace,int items,int delivered,int remaining,
                              int httpCount,boolean poll,long collectMs,long verifyMs) {
        batchDelivery(id,report,trace,items,delivered,remaining,httpCount,poll,false,collectMs,verifyMs);
    }

    public void batchDelivery(String id,Long report,String trace,int items,int delivered,int remaining,
                              int httpCount,boolean poll,boolean stream,long collectMs,long verifyMs) {
        var actor=EnterpriseIdentityContext.verifiedActor();
        if(actor==null||!ready)return;
        try {
            offer(new Event(UUID.randomUUID().toString(),"BATCH",System.currentTimeMillis(),
                    actor.userId(),actor.organizationId(),report,null,null,validTrace(trace)?trace:null,
                    null,false,collectMs+verifyMs,null,null,null,null,true,id.replace("-",""),
                    timingJson(Map.of("httpCount",stream?1L:(long)httpCount,"batchItems",(long)items,
                            "batchDelivered",(long)delivered,"batchRemaining",(long)remaining,
                            "poll",poll?1L:0L,"collect",collectMs,"verify",verifyMs,
                            "streamFrame",stream?(long)httpCount:0L))));
        }catch(RuntimeException failure){dropped.incrementAndGet();}
    }

    public void canvasServer(Long report,String trace,long elapsed,Map<String,Long> stages) {
        var actor=EnterpriseIdentityContext.verifiedActor();
        if(actor==null||!ready)return;
        try {
            offer(new Event(UUID.randomUUID().toString(),"CANVAS",System.currentTimeMillis(),actor.userId(),
                    actor.organizationId(),report,null,null,validTrace(trace)?trace:null,null,false,
                    elapsed,null,null,null,null,true,null,timingJson(stages)));
        }catch(RuntimeException failure){dropped.incrementAndGet();}
    }

    void samplePool(long now) {
        if(now<nextPoolSample)return;
        nextPoolSample=now+15000;
        var sample=poolSnapshot();
        if(sample==null)return;
        offer(new Event(UUID.randomUUID().toString(),"POOL",now,0L,0L,null,null,null,null,
                null,false,0,null,null,null,null,true,null,timingJson(Map.of(
                "poolActive",(long)sample.active(),"poolIdle",(long)sample.idle(),"poolTotal",(long)sample.total(),
                "poolWaiting",(long)sample.waiting(),"poolMaximum",(long)sample.maximum()))));
    }

    @Scheduled(initialDelay=5000,fixedDelay=2000)
    public void flush() {
        if (!ready) return;
        samplePool(System.currentTimeMillis());
        // Bound work per tick even if producers keep filling the queue during a flush.
        int remaining = Math.min(queue.size(), BATCH_SIZE * MAX_BATCHES_PER_FLUSH);
        List<Event> batch = new ArrayList<>(BATCH_SIZE);
        while (remaining > 0) {
            batch.clear();
            int count = queue.drainTo(batch, Math.min(remaining, BATCH_SIZE));
            if (count == 0) break;
            remaining -= count;
            try {
                List<Object[]> values = batch.stream().map(e -> new Object[]{
                    e.id(),e.kind(),e.at(),e.uid(),e.oid(),e.report(),e.chart(),e.source(),e.trace(),
                    e.sql(),e.truncated(),e.elapsed(),e.pool(),e.execute(),e.read(),e.rows(),e.success(),e.queryId(),e.timingJson()
                }).toList();
                jdbc.batchUpdate("""
                    INSERT INTO core_performance_event
                    (id,kind,created_at,user_id,org_id,report_id,chart_id,source_id,trace_id,sql_text,
                     truncated,elapsed_ms,pool_ms,execute_ms,read_ms,row_count,success,query_id,timing_json)
                    VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """, values);
            } catch (RuntimeException failure) {
                dropped.addAndGet(count);
                LOG.warn("Performance monitoring batch discarded: {}", failure.getClass().getSimpleName());
                break;
            }
        }
        long now = System.currentTimeMillis();
        if (now >= nextCleanup) {
            nextCleanup = now + 60000;
            try {
                int removed = jdbc.update("DELETE FROM core_performance_event WHERE created_at < ? LIMIT 1000",
                        now - Duration.ofDays(7).toMillis());
                // A full batch means backlog may remain. Continue on the next scheduled
                // flush instead of accumulating more expired rows than we can delete.
                if (removed == 1000) nextCleanup = now;
            } catch (RuntimeException failure) {
                LOG.warn("Performance retention cleanup failed: {}",failure.getClass().getSimpleName());
            }
        }
    }

    public record Search(String kind, Long from, Long to, String keyword, Boolean success,
                         Long minMs, String trace, Long reportId, Long userId, Long orgId,
                         Integer page, Integer size, String queryId,String queryPhase) {
        public Search(String kind,Long from,Long to,String keyword,Boolean success,Long minMs,
                      String trace,Long reportId,Long userId,Long orgId,Integer page,Integer size,String queryId) {
            this(kind,from,to,keyword,success,minMs,trace,reportId,userId,orgId,page,size,queryId,null);
        }
        public Search(String kind,Long from,Long to,String keyword,Boolean success,Long minMs,
                      String trace,Long reportId,Long userId,Long orgId,Integer page,Integer size) {
            this(kind,from,to,keyword,success,minMs,trace,reportId,userId,orgId,page,size,null);
        }
    }
    public record Row(String id,String kind,long createdAt,String userId,String userName,
                      String orgId,String orgName,String reportId,String reportName,String chartId,
                      String sourceId,String sourceName,String trace,String sql,boolean truncated,
                      long elapsedMs,Long poolMs,Long executeMs,Long readMs,Long rows,boolean success,String queryId,String timingJson) {}
    public record PoolSnapshot(int active,int idle,int total,int waiting,int maximum) {}
    public record Summary(long samples,Double meanMs,Long maxMs) {}
    public record Result(List<Row> records,long total,boolean available,long dropped,int pending,PoolSnapshot metadataPool,Summary summary) {}

    private PoolSnapshot poolSnapshot() {
        try {
            var ds=jdbc.getDataSource();
            if(ds==null)return null;
            com.zaxxer.hikari.HikariDataSource pool;
            if(ds instanceof com.zaxxer.hikari.HikariDataSource direct)pool=direct;
            else if(ds.isWrapperFor(com.zaxxer.hikari.HikariDataSource.class))pool=ds.unwrap(com.zaxxer.hikari.HikariDataSource.class);
            else return null;
            var stats=pool.getHikariPoolMXBean();
            return stats==null?null:new PoolSnapshot(stats.getActiveConnections(),stats.getIdleConnections(),
                    stats.getTotalConnections(),stats.getThreadsAwaitingConnection(),pool.getMaximumPoolSize());
        }catch(java.sql.SQLException|RuntimeException unavailable){return null;}
    }

    public Result search(Search q) {
        access.requireSystemAdmin();
        if (q==null) throw invalid();
        if (!ready) return new Result(List.of(),0,false,dropped.get(),queue.size(),poolSnapshot(),null);
        long now = System.currentTimeMillis();
        var day = LocalDate.now(ZoneId.systemDefault());
        long from = q.from() == null ? day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() : q.from();
        long to = q.to() == null ? day.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() : q.to();
        if (from < 0 || to <= from || to - from > Duration.ofDays(31).toMillis()
                || to > now + Duration.ofDays(2).toMillis()
                || (q.kind()==null || !Set.of("REPORT","SQL","CHART_SERVER","CHART_CLIENT","FIRST_PAINT","BATCH","CANVAS","POOL").contains(q.kind()))) throw invalid();
        int size = Math.max(1,Math.min(100,q.size()==null?20:q.size()));
        int page = Math.max(1,Math.min(10000,q.page()==null?1:q.page()));
        String joins = """
            FROM core_performance_event e
            LEFT JOIN core_resource r ON r.resource_id=e.report_id AND r.resource_type IN ('panel','screen')
            LEFT JOIN core_resource d ON d.resource_id=e.source_id AND d.resource_type='datasource'
            LEFT JOIN core_user u ON u.id=e.user_id
            LEFT JOIN core_org o ON o.id=e.org_id
            WHERE e.kind=? AND e.created_at>=? AND e.created_at<?
            """;
        StringBuilder where = new StringBuilder(joins);
        List<Object> args = new ArrayList<>(List.of(q.kind(),from,to));
        if (q.success()!=null) { where.append(" AND e.success=?"); args.add(q.success()); }
        if (q.minMs()!=null) { where.append(" AND e.elapsed_ms>=?"); args.add(Math.max(0,q.minMs())); }
        if (q.trace()!=null && !q.trace().isBlank()) {
            if (!validTrace(q.trace()) || q.reportId()==null || q.userId()==null || q.orgId()==null) throw invalid();
            where.append(" AND e.trace_id=? AND e.report_id=? AND e.user_id=? AND e.org_id=?");
            args.addAll(List.of(q.trace(),q.reportId(),q.userId(),q.orgId()));
        }
        if(q.queryId()!=null && !q.queryId().isBlank()) {
            if(!validTrace(q.queryId()) || !validTrace(q.trace()))throw invalid();
            where.append(" AND e.query_id=?");args.add(q.queryId());
        }
        if (q.keyword()!=null && !q.keyword().isBlank()) {
            String keyword=q.keyword().strip();
            if (keyword.length()>128) throw invalid();
            if (validTrace(keyword)) {
                where.append(" AND e.query_id=?");
                args.add(keyword);
            } else {
                String like="%"+keyword.replace("!","!!").replace("%","!%").replace("_","!_")+"%";
                where.append(" AND (r.name LIKE ? ESCAPE '!' OR d.name LIKE ? ESCAPE '!' OR u.name LIKE ? ESCAPE '!' OR e.sql_text LIKE ? ESCAPE '!' OR CAST(e.report_id AS CHAR) LIKE ? ESCAPE '!')");
                args.addAll(Collections.nCopies(5,like));
            }
        }
        if(q.queryPhase()!=null&&!q.queryPhase().isBlank()){
            if(!"CHART_SERVER".equals(q.kind())||!Set.of("early","normal").contains(q.queryPhase()))throw invalid();
            where.append(" AND (e.timing_json LIKE ? OR e.timing_json LIKE ?)");
            String marker="early".equals(q.queryPhase())?"%\"earlyQuery\":1":"%\"earlyQuery\":0";
            args.add(marker+",%");args.add(marker+"}");
        }
        Summary summary=null;
        long total;
        if("CHART_SERVER".equals(q.kind())){
            summary=jdbc.queryForObject("SELECT COUNT(*),AVG(e.elapsed_ms),MAX(e.elapsed_ms) "+where,
                    (rs,i)->new Summary(rs.getLong(1),rs.getObject(2,Double.class),rs.getObject(3,Long.class)),args.toArray());
            total=summary==null?0:summary.samples();
        }else{
            Long count=jdbc.queryForObject("SELECT COUNT(*) "+where,Long.class,args.toArray());
            total=count==null?0:count;
        }
        args.add(size);args.add((page-1)*size);
        List<Row> rows=jdbc.query("""
            SELECT e.*,r.name AS report_name,d.name AS source_name,u.name AS user_name,o.name AS org_name
            """+where+" ORDER BY e.created_at DESC,e.id DESC LIMIT ? OFFSET ?",(rs,i)->new Row(
                rs.getString("id"),rs.getString("kind"),rs.getLong("created_at"),
                rs.getString("user_id"),rs.getString("user_name"),rs.getString("org_id"),rs.getString("org_name"),
                rs.getString("report_id"),rs.getString("report_name"),rs.getString("chart_id"),
                rs.getString("source_id"),rs.getString("source_name"),rs.getString("trace_id"),
                rs.getString("sql_text"),rs.getBoolean("truncated"),rs.getLong("elapsed_ms"),
                rs.getObject("pool_ms",Long.class),rs.getObject("execute_ms",Long.class),
                rs.getObject("read_ms",Long.class),rs.getObject("row_count",Long.class),rs.getBoolean("success"),
                rs.getString("query_id"),rs.getString("timing_json")
            ),args.toArray());
        return new Result(rows,total,true,dropped.get(),queue.size(),poolSnapshot(),summary);
    }
    private static DEException invalid() {
        return DEException.of(ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
    }
}
