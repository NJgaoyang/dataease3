package io.dataease.enterprise.service;

import java.sql.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Reads exact, authorized StarRocks catalog metadata. No business SQL is executed. */
final class StarRocksColumnCatalog {
    private final Connection connection;
    private final StarRocksViewLineageService.ObjectName context;
    private final long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);

    private StarRocksColumnCatalog(Connection connection,StarRocksViewLineageService.ObjectName context){
        this.connection=connection;this.context=context;
    }

    static StarRocksColumnCatalog open(Connection connection)throws SQLException{
        if(connection==null)throw new SQLException("Metadata connection unavailable");
        try(var stmt=connection.createStatement()){
            stmt.setQueryTimeout(5);
            try(var rows=stmt.executeQuery("SELECT CATALOG(), DATABASE()")){
                if(!rows.next())return null;
                String catalog=rows.getString(1),database=rows.getString(2);
                if(!StarRocksViewLineageService.identifier(catalog)||!StarRocksViewLineageService.identifier(database))return null;
                return new StarRocksColumnCatalog(connection,new StarRocksViewLineageService.ObjectName(catalog,database,""));
            }
        }catch(SQLSyntaxErrorException unsupported){
            // Older versions cannot certify cross-catalog identifiers.
            return null;
        }
    }

    String contextKey(){return context.catalog()+"."+context.database();}

    List<String> columns(String reference)throws SQLException{
        if(System.nanoTime()>deadline)throw new SQLTimeoutException("Metadata traversal timeout");
        var table=StarRocksViewLineageService.resolveReference(context,reference);
        if(table==null)throw new SQLException("Unresolved table identifier");
        // Catalog identifier has already passed the strict ASCII identifier check.
        String schema=String.valueOf((char)96)+table.catalog()+(char)96+".information_schema.";
        try(var statement=connection.prepareStatement("SELECT TABLE_CATALOG,TABLE_SCHEMA,TABLE_NAME FROM "+schema+
                "tables WHERE TABLE_SCHEMA=? AND TABLE_NAME=? LIMIT 2")){
            bind(statement,table);
            try(var rows=statement.executeQuery()){
                if(!rows.next()||!StarRocksViewLineageService.sameCatalog(table.catalog(),rows.getString(1))
                        ||!table.database().equals(rows.getString(2))||!table.table().equals(rows.getString(3))||rows.next())
                    throw new SQLException("Table metadata not visible or ambiguous");
            }
        }
        // Some StarRocks versions return NULL for columns.TABLE_CATALOG. The
        // explicitly qualified query and separately verified table bind its scope.
        try(var statement=connection.prepareStatement("SELECT TABLE_CATALOG,TABLE_SCHEMA,TABLE_NAME,COLUMN_NAME,ORDINAL_POSITION FROM "
                +schema+"columns WHERE TABLE_SCHEMA=? AND TABLE_NAME=? ORDER BY ORDINAL_POSITION LIMIT 1001")){
            bind(statement,table);
            try(var rows=statement.executeQuery()){
                List<String> result=new ArrayList<>();
                Set<String> names=new HashSet<>();
                int previous=0;
                while(rows.next()){
                    String catalog=rows.getString(1),column=rows.getString(4);
                    int ordinal=rows.getInt(5);
                    if(rows.wasNull()||ordinal<=previous||result.size()>=1000
                            ||(catalog!=null&&!StarRocksViewLineageService.sameCatalog(table.catalog(),catalog))
                            ||!table.database().equals(rows.getString(2))||!table.table().equals(rows.getString(3))
                            ||column==null||column.isBlank()||column.length()>512||!names.add(column))
                        throw new SQLException("Column metadata not visible or ambiguous");
                    result.add(column);previous=ordinal;
                }
                if(result.isEmpty())throw new SQLException("Column metadata unavailable");
                return List.copyOf(result);
            }
        }
    }
    private static void bind(PreparedStatement statement,StarRocksViewLineageService.ObjectName table)throws SQLException{
        statement.setString(1,table.database());statement.setString(2,table.table());statement.setQueryTimeout(5);
    }
}
