import io.dataease.datasource.security.JdbcUrlSecurityPolicy;
import io.dataease.exception.DEException;
import io.dataease.extensions.datasource.provider.JdbcDriverPolicy;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;

public class Regression {
    private static int checks;

    public static void main(String[] args) throws Exception {
        Map<String, String> drivers = Map.ofEntries(
                Map.entry("mysql", "org.mariadb.jdbc.Driver"),
                Map.entry("mongo", "org.mariadb.jdbc.Driver"),
                Map.entry("mariadb", "org.mariadb.jdbc.Driver"),
                Map.entry("starrocks", "org.mariadb.jdbc.Driver"),
                Map.entry("doris", "org.mariadb.jdbc.Driver"),
                Map.entry("tidb", "org.mariadb.jdbc.Driver"),
                Map.entry("impala", "com.cloudera.impala.jdbc.Driver"),
                Map.entry("sqlserver", "com.microsoft.sqlserver.jdbc.SQLServerDriver"),
                Map.entry("oracle", "oracle.jdbc.driver.OracleDriver"),
                Map.entry("db2", "com.ibm.db2.jcc.DB2Driver"),
                Map.entry("gaussdb", "com.huawei.gaussdb.jdbc.Driver"),
                Map.entry("pg", "org.postgresql.Driver"),
                Map.entry("redshift", "com.amazon.redshift.jdbc42.Driver"),
                Map.entry("h2", "org.h2.Driver"),
                Map.entry("ck", "com.clickhouse.jdbc.ClickHouseDriver"),
                Map.entry("sqlite", "org.sqlite.JDBC")
        );
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            drivers.forEach((type, driver) -> {
                equal(driver, JdbcDriverPolicy.trustedDriverClass(type.toUpperCase(Locale.ROOT)));
                equal(driver, JdbcDriverPolicy.resolveDriverClass(type, null));
                equal(driver, JdbcDriverPolicy.resolveDriverClass(type, ""));
                equal(driver, JdbcDriverPolicy.resolveDriverClass(type, " \t"));
                equal(driver, JdbcDriverPolicy.resolveDriverClass(type, driver));
                equal(driver, JdbcUrlSecurityPolicy.trustedDriverClass(type));
                equal(driver, JdbcUrlSecurityPolicy.resolveDriverClass(type, driver));
                rejected(() -> JdbcDriverPolicy.resolveDriverClass(type, "java.lang.Runtime"));
                rejected(() -> JdbcUrlSecurityPolicy.resolveDriverClass(type, "java.lang.Runtime"));
            });
        } finally {
            Locale.setDefault(previous);
        }
        for (String type : new String[] {null, "", "unknown"}) {
            rejected(() -> JdbcDriverPolicy.trustedDriverClass(type));
            rejected(() -> JdbcDriverPolicy.resolveDriverClass(type, "org.mariadb.jdbc.Driver"));
        }
        rejected(() -> JdbcDriverPolicy.resolveDriverClass("mysql", "org.postgresql.Driver"));
        rejected(() -> JdbcDriverPolicy.resolveDriverClass("mysql", "org.mariadb.jdbc.Driver "));

        for (String type : new String[] {"pg", "kingbase", "redshift"}) {
            String prefix;
            if (type.equals("pg")) {
                prefix = "jdbc:postgresql://127.0.0.1:1/db";
            } else if (type.equals("kingbase")) {
                prefix = "jdbc:kingbase8://127.0.0.1:1/db";
            } else {
                prefix = "jdbc:redshift://127.0.0.1:1/db";
            }
            String driver = drivers.get(type);
            rejectedIllegal(() -> JdbcUrlSecurityPolicy.validate(type, driver, prefix + "?loggerFile=/opt/apps/de_fw_proof.log", ""));
            rejectedIllegal(() -> JdbcUrlSecurityPolicy.validate(type, driver, prefix + "?loggerLevel=TRACE", ""));
            rejectedIllegal(() -> JdbcUrlSecurityPolicy.validate(type, driver, prefix + "?logger=off", ""));
            rejectedIllegal(() -> JdbcUrlSecurityPolicy.validate(type, driver, prefix + "?loggerFile=/opt/apps/de_fw_proof.log", "loggerFile=/tmp/other.log"));
            equal(prefix + "?currentSchema=public", JdbcUrlSecurityPolicy.validate(type, driver, prefix + "?currentSchema=public", ""));
        }
        rejectedIllegal(() -> JdbcUrlSecurityPolicy.validate("kingbase", drivers.get("kingbase"), "jdbc:postgresql://127.0.0.1:1/db", ""));
        String windowsH2 = "jdbc:h2:C:\\Users\\75269/opt/dataease3.0/desktop_data;AUTO_SERVER=TRUE;AUTO_RECONNECT=TRUE;MODE=MySQL;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DATABASE_TO_UPPER=FALSE";
        equal(windowsH2, JdbcUrlSecurityPolicy.validate("h2", drivers.get("h2"), windowsH2, ""));
        rejectedIllegal(() -> JdbcUrlSecurityPolicy.validate("h2", drivers.get("h2"),
                "jdbc:h2:mem:pwn\\;CREATE ALIAS EXEC AS 'void x(String c){}'", ""));
        rejectedIllegal(() -> JdbcUrlSecurityPolicy.validate("h2", drivers.get("h2"),
                "jdbc:h2:mem:pwn;LOCK_TIMEOUT=0\\;CREATE ALIAS EXEC AS 'void x(String c){}'", ""));
        rejectedIllegal(() -> JdbcUrlSecurityPolicy.validate("h2", drivers.get("h2"),
                "jdbc:h2:mem:pwn%5c;CREATE ALIAS EXEC AS 'void x(String c){}'", ""));
        String db2 = "jdbc:db2://127.0.0.1:1/db";
        rejectedIllegal(() -> JdbcUrlSecurityPolicy.validate("db2", drivers.get("db2"),
                db2 + ":traceFile=/data/db2_attack.trc;traceLevel=-1;", ""));
        rejectedIllegal(() -> JdbcUrlSecurityPolicy.validate("db2", drivers.get("db2"),
                db2, "traceFile=/data/db2_attack.trc"));
        rejectedIllegal(() -> JdbcUrlSecurityPolicy.validate("db2", drivers.get("db2"),
                db2 + ":traceDirectory=/data/trace;", ""));
        equal(db2 + ":currentSchema=PUBLIC;", JdbcUrlSecurityPolicy.validate("db2", drivers.get("db2"),
                db2 + ":currentSchema=PUBLIC;", ""));
        System.out.println("PASS: " + checks + " checks; SDK/core driver and URL policy");
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("Expected " + expected + ", got " + actual);
        }
        checks++;
    }

    private static void rejected(Runnable action) {
        try {
            action.run();
        } catch (DEException exception) {
            String message = exception.getMessage();
            if ("invalid driver".equals(message) || (message != null && message.startsWith("Illegal driver class"))) {
                checks++;
                return;
            }
            throw new AssertionError("Unexpected rejection message: " + message);
        }
        throw new AssertionError("Expected invalid driver rejection");
    }

    private static void rejectedIllegal(Runnable action) {
        try {
            action.run();
        } catch (DEException exception) {
            if (exception.getMessage() == null || !exception.getMessage().startsWith("Illegal")) {
                throw new AssertionError("Unexpected rejection message: " + exception.getMessage());
            }
            checks++;
            return;
        }
        throw new AssertionError("Expected illegal JDBC URL rejection");
    }

}
