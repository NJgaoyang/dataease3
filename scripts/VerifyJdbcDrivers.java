import java.sql.Driver;
import java.util.List;

/** Source launcher checks the actual assembled lib/* classpath without opening connections. */
class VerifyJdbcDrivers {
    public static void main(String[] args) {
        var drivers=List.of(
                "com.mysql.cj.jdbc.Driver",
                "org.mariadb.jdbc.Driver",
                "com.cloudera.impala.jdbc.Driver",
                "com.clickhouse.jdbc.ClickHouseDriver",
                "com.ibm.db2.jcc.DB2Driver",
                "com.huawei.gaussdb.jdbc.Driver",
                "com.kingbase8.Driver",
                "com.microsoft.sqlserver.jdbc.SQLServerDriver",
                "oracle.jdbc.driver.OracleDriver",
                "org.postgresql.Driver",
                "com.amazon.redshift.jdbc42.Driver",
                "dm.jdbc.driver.DmDriver",
                "org.h2.Driver",
                "org.sqlite.JDBC");
        boolean valid=true;
        for(String name:drivers){
            try{
                Class<?> type=Class.forName(name,true,VerifyJdbcDrivers.class.getClassLoader());
                if(!Driver.class.isAssignableFrom(type))throw new IllegalStateException("Not a JDBC driver");
                System.out.println("JDBC class OK: "+name);
            }catch(ClassNotFoundException|LinkageError|RuntimeException e){
                valid=false;
                System.err.println("Missing or unusable JDBC driver "+name+": "+e);
            }
        }
        if(!valid)System.exit(1);
    }
}
