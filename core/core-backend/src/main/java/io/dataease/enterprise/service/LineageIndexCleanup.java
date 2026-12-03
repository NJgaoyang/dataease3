package io.dataease.enterprise.service;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Bounded cleanup of rebuildable derived lineage metadata, not a business sync job. */
@Component
@Profile("standalone")
public class LineageIndexCleanup {
    private final JdbcTemplate jdbc;
    public LineageIndexCleanup(JdbcTemplate jdbc){this.jdbc=jdbc;}

    @Scheduled(initialDelayString="${dataease.lineage.cleanup.initial-delay-ms:300000}",
               fixedDelayString="${dataease.lineage.cleanup.fixed-delay-ms:3600000}")
    @Transactional
    public void cleanup(){
        long before=System.currentTimeMillis()-30L*24*60*60*1000;
        jdbc.update("""
                DELETE FROM core_lineage_graph_index
                WHERE updated_at<? OR NOT EXISTS (
                  SELECT 1 FROM core_dataset_group g WHERE g.id=core_lineage_graph_index.dataset_id AND g.node_type='dataset')
                LIMIT 500
                """,before);
        jdbc.update("""
                DELETE FROM core_lineage_projection_index
                WHERE updated_at<? OR NOT EXISTS (
                  SELECT 1 FROM core_dataset_table t WHERE t.id=core_lineage_projection_index.input_id
                    AND t.dataset_group_id=core_lineage_projection_index.dataset_id
                    AND t.datasource_id=core_lineage_projection_index.datasource_id AND t.type='sql')
                LIMIT 500
                """,before);
        jdbc.update("""
                DELETE FROM core_lineage_input_index
                WHERE updated_at<? OR NOT EXISTS (
                  SELECT 1 FROM core_dataset_table t WHERE t.id=core_lineage_input_index.input_id
                    AND t.dataset_group_id=core_lineage_input_index.dataset_id AND t.type='sql')
                LIMIT 500
                """,before);
    }
}
