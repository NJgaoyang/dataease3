package io.dataease.listener.sql;

import io.dataease.initSql.Version;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.engine.jdbc.Size;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Types;
import java.util.List;

/** Fresh databases may already have both columns via the entity mapping. Old rows stay opted out. */
@Component
public class AiModelFailoverInit implements CoreSqlBlock {
    private final JdbcTemplate jdbc;
    private final EntityManagerFactory factory;

    public AiModelFailoverInit(JdbcTemplate jdbc, EntityManagerFactory factory) {
        this.jdbc = jdbc;
        this.factory = factory;
    }

    @Override public Version getVersion() { return new Version("2.64"); }

    @Override public void execute() {
        var session = factory.unwrap(SessionFactoryImplementor.class);
        var types = session.getTypeConfiguration().getDdlTypeRegistry();
        add("fallback_identifier", types.getTypeName(Types.VARCHAR, Size.length(256)));
        add("fallback_vision", types.getTypeName(Types.BOOLEAN, session.getJdbcServices().getDialect()));
    }

    private void add(String column, String type) {
        var present = jdbc.execute((ConnectionCallback<Boolean>) connection -> {
            for (String table : List.of("core_ai_model", "CORE_AI_MODEL")) {
                try (var fields = connection.getMetaData().getColumns(
                        connection.getCatalog(), connection.getSchema(), table, null)) {
                    while (fields.next()) {
                        if (table.equalsIgnoreCase(fields.getString("TABLE_NAME"))
                                && column.equalsIgnoreCase(fields.getString("COLUMN_NAME"))) return true;
                    }
                }
            }
            return false;
        });
        if (!Boolean.TRUE.equals(present)) jdbc.execute("alter table core_ai_model add " + column + " " + type);
    }
}
