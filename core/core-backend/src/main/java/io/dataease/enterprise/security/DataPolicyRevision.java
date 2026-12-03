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
        jdbc.update("""
                INSERT INTO core_data_policy_revision(id,revision) VALUES(1,1)
                ON DUPLICATE KEY UPDATE revision=revision+1
                """);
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

    public static boolean matches(Long captured,long current){
        return captured!=null&&captured==current;
    }
}
