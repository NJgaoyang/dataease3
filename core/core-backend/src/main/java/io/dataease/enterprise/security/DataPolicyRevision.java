package io.dataease.enterprise.security;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Conservative global generation for persisted export artifacts; mutations update it in the same transaction. */
@Service
public class DataPolicyRevision {
    private final JdbcTemplate jdbc;
    public DataPolicyRevision(JdbcTemplate jdbc){this.jdbc=jdbc;}

    @Transactional(propagation=Propagation.MANDATORY)
    public void bump(){
        increment(1L);
        increment(0L);
        increment(2L);
        increment(3L);
    }

    // Row 1 remains the global export/query generation. Row 0 covers changes whose
    // impact cannot safely be narrowed; negative keys are dataset generations.
    @Transactional(propagation=Propagation.MANDATORY)
    public void bumpDataset(Long datasetId){
        if(datasetId==null||datasetId<=0)throw new IllegalArgumentException("Invalid dataset id");
        increment(1L);
        increment(-datasetId);
        increment(2L);
        increment(3L);
    }

    /** Draft changes invalidate query/export artifacts, not the browser's authorization baseline. */
    @Transactional(propagation=Propagation.MANDATORY)
    public void bumpBusiness(){
        increment(1L);
        increment(3L);
    }

    /** Only a proved local publication may preserve shared metadata generations.
     * Its report publication revision is advanced by the same transaction. */
    @Transactional(propagation=Propagation.MANDATORY)
    public void bumpLocalPublicationBusiness(){
        increment(1L);
    }

    @Transactional(readOnly=true,propagation=Propagation.REQUIRES_NEW)
    public long sharedMetadataCurrent(){
        return jdbc.query("SELECT revision FROM core_data_policy_revision WHERE id=3",
                (r,i)->r.getLong(1)).stream().findFirst().orElse(0L);
    }

    public record QueryVersions(long global, long security, long metadata, long deletion) {}

    // One committed statement keeps the four generations consistent even during a policy change.
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public QueryVersions queryVersions() {
        long[] revisions = new long[6];
        jdbc.query("SELECT id, revision FROM core_data_policy_revision WHERE id IN (1, 2, 3, 5)",
                rs -> { revisions[rs.getInt(1)] = rs.getLong(2); });
        return new QueryVersions(revisions[1], revisions[2], revisions[3], revisions[5]);
    }

    public record CacheVersions(long global,long shared,long publication){}

    // Read all three generations from one committed statement, not independent
    // snapshots. A query captured before a mutation cannot populate a new key.
    @Transactional(readOnly=true,propagation=Propagation.REQUIRES_NEW)
    public CacheVersions cacheVersions(Long canvasId){
        if(canvasId==null||canvasId<=0)throw new IllegalArgumentException("Invalid canvas id");
        return jdbc.queryForObject("""
                SELECT COALESCE((SELECT revision FROM core_data_policy_revision WHERE id=1),0),
                       COALESCE((SELECT revision FROM core_data_policy_revision WHERE id=3),0),
                       COALESCE((SELECT revision FROM core_canvas_publication_revision WHERE canvas_id=?),0)
                """,(r,i)->new CacheVersions(r.getLong(1),r.getLong(2),r.getLong(3)),canvasId);
    }

    /** Report versions are independent of dataset and authorization generations. */
    @Transactional(propagation=Propagation.MANDATORY)
    public void bumpPublication(Long canvasId){
        if(canvasId==null||canvasId<=0)throw new IllegalArgumentException("Invalid canvas id");
        jdbc.update("INSERT INTO core_canvas_publication_revision(canvas_id,revision) VALUES(?,1) "
                +"ON DUPLICATE KEY UPDATE revision=revision+1",canvasId);
        // Browsers opened before this feature cannot observe a report scope.
        // Their compatibility heartbeat must still invalidate after a publication.
        increment(4L);
    }

    @Transactional(readOnly=true,propagation=Propagation.REQUIRES_NEW)
    public long legacyPublicationCurrent(){
        return jdbc.query("SELECT revision FROM core_data_policy_revision WHERE id=4",
                (r,i)->r.getLong(1)).stream().findFirst().orElse(0L);
    }

    @Transactional(readOnly=true,propagation=Propagation.REQUIRES_NEW)
    public long publicationCurrent(Long canvasId){
        if(canvasId==null||canvasId<=0)throw new IllegalArgumentException("Invalid canvas id");
        return jdbc.query("SELECT revision FROM core_canvas_publication_revision WHERE canvas_id=?",
                (r,i)->r.getLong(1),canvasId).stream().findFirst().orElse(0L);
    }

    /**
     * A deletion proved independent from other persisted reports. Keep the
     * global query/export and metadata guards, and a separate generation for
     * permission snapshots and consumers without a verified report scope.
     */
    @Transactional(propagation=Propagation.MANDATORY)
    public void bumpIsolatedDeletion(Long datasetId, Long canvasId){
        if(datasetId!=null&&datasetId<=0 || canvasId!=null&&canvasId<=0)
            throw new IllegalArgumentException("Invalid deletion scope");
        increment(1L);
        increment(3L);
        increment(5L);
        if(datasetId!=null)increment(-datasetId);
        if(canvasId!=null)bumpPublication(canvasId);
        else increment(4L);
    }

    @Transactional(readOnly=true,propagation=Propagation.REQUIRES_NEW)
    public long deletionCurrent(){
        return jdbc.query("SELECT revision FROM core_data_policy_revision WHERE id=5",
                (r,i)->r.getLong(1)).stream().findFirst().orElse(0L);
    }

    private void increment(long id){
        jdbc.update("INSERT INTO core_data_policy_revision(id,revision) VALUES(?,1) "
                +"ON DUPLICATE KEY UPDATE revision=revision+1",id);
    }

    public record Versions(long global,long broad,long security,java.util.Map<Long,Long> datasets){}

    @Transactional(readOnly=true,propagation=Propagation.REQUIRES_NEW)
    public Versions versions(java.util.Collection<Long> datasets){
        if(datasets==null||datasets.size()>256||datasets.stream().anyMatch(id->id==null||id<=0))
            throw new IllegalArgumentException("Invalid policy scope");
        var keys=new java.util.LinkedHashSet<Long>();
        keys.add(1L);keys.add(0L);keys.add(2L);
        datasets.forEach(id->keys.add(-id));
        String placeholders=String.join(",",java.util.Collections.nCopies(keys.size(),"?"));
        var values=new java.util.HashMap<Long,Long>();
        jdbc.query("SELECT id,revision FROM core_data_policy_revision WHERE id IN ("+placeholders+")",
                rs->{values.put(rs.getLong(1),rs.getLong(2));},keys.toArray());
        var scoped=new java.util.LinkedHashMap<Long,Long>();
        datasets.forEach(id->scoped.put(id,values.getOrDefault(-id,0L)));
        return new Versions(values.getOrDefault(1L,0L),values.getOrDefault(0L,0L),values.getOrDefault(2L,0L),scoped);
    }

    /** Serialize session rotation with policy writes without invalidating global query caches. */
    @Transactional(propagation=Propagation.MANDATORY)
    public void lockCurrent(){
        jdbc.update("""
                INSERT INTO core_data_policy_revision(id,revision) VALUES(1,0)
                ON DUPLICATE KEY UPDATE revision=revision
                """);
    }

    @Transactional(readOnly=true,propagation=Propagation.REQUIRES_NEW)
    public long current(){
        return jdbc.query("SELECT revision FROM core_data_policy_revision WHERE id=1",
                (r,i)->r.getLong(1)).stream().findFirst().orElse(0L);
    }

    // Only for a mutation that already holds lockCurrent(): read its own
    // transactional changes rather than a separate committed snapshot.
    @Transactional(propagation=Propagation.MANDATORY)
    public long securityCurrentInMutation(){
        return readSecurity();
    }

    @Transactional(readOnly=true,propagation=Propagation.REQUIRES_NEW)
    public long securityCurrent(){
        return readSecurity();
    }

    private long readSecurity(){
        return jdbc.query("SELECT revision FROM core_data_policy_revision WHERE id=2",
                (r,i)->r.getLong(1)).stream().findFirst().orElse(0L);
    }

    public static boolean matches(Long captured,long current){
        return captured!=null&&captured==current;
    }
}
