package io.dataease.listener.sql;

import io.dataease.ai.dao.entity.CoreAiReportHistory;
import io.dataease.initSql.Version;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

@Component
public class AiReportHistoryInit implements CoreSqlBlock {
    private final AiConfigurationInit schema;
    public AiReportHistoryInit(JdbcTemplate jdbc,EntityManagerFactory factory,EntityManager em,PlatformTransactionManager manager) {
        schema=new AiConfigurationInit(jdbc,factory,em,manager);
    }
    @Override public Version getVersion(){return new Version("2.62");}
    @Override public void execute(){
        schema.create(CoreAiReportHistory.class);
        schema.index("core_ai_report_history","idx_ai_report_history_owner","owner_id,org_id,created_at",false);
        schema.index("core_ai_report_history","idx_ai_report_history_expiry","expires_at",false);
    }
}
