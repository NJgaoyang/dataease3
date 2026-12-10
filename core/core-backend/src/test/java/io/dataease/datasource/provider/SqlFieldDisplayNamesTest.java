package io.dataease.datasource.provider;

import io.dataease.extensions.datasource.dto.DatasourceSchemaDTO;
import io.dataease.extensions.datasource.dto.TableField;
import org.junit.jupiter.api.Test;

import java.sql.DriverManager;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class SqlFieldDisplayNamesTest {
    private static SqlFieldDisplayNames.Field col(String name, String comment) {
        return new SqlFieldDisplayNames.Field(name, comment);
    }
    private static List<SqlFieldDisplayNames.Field> columns(SqlFieldDisplayNames.TableRef table) {
        return switch (table.name()) {
            case "orders" -> List.of(col("id", "订单编号"), col("amount", "订单金额"), col("note", ""));
            case "users" -> List.of(col("id", "用户编号"), col("name", "客户名称"));
            default -> List.of();
        };
    }
    private static List<TableField> result(String... labels) {
        return Arrays.stream(labels).map(label -> {
            var field = new TableField();
            field.setOriginName(label);
            field.setName(label);
            field.setType("VARCHAR");
            return field;
        }).toList();
    }
    private static void check(String sql, List<String> names, String... labels) throws Exception {
        var fields = result(labels);
        SqlFieldDisplayNames.apply(sql, fields, SqlFieldDisplayNamesTest::columns);
        assertEquals(names, fields.stream().map(TableField::getName).toList());
        assertEquals(Arrays.asList(labels), fields.stream().map(TableField::getOriginName).toList());
        assertTrue(fields.stream().allMatch(f -> "VARCHAR".equals(f.getType())));
    }

    @Test void simpleColumnsAndStar() throws Exception {
        check("select id, amount, note from orders", List.of("订单编号", "订单金额", "note"), "id", "amount", "note");
        check("select * from orders", List.of("订单编号", "订单金额", "note"), "id", "amount", "note");
    }
    @Test void explicitAliasWinsEvenWhenEqualToOriginalName() throws Exception {
        check("select id as id, amount AS total, note from orders", List.of("id", "total", "note"), "id", "total", "note");
        check("select id AS \"编码\", amount from orders", List.of("编码", "订单金额"), "编码", "amount");
    }
    @Test void jdbcPhysicalNamesDoNotSuppressOtherCommentsWhenAnAliasIsPresent() throws Exception {
        var fields = result("id", "amount");
        fields.getFirst().setName("order_id");
        SqlFieldDisplayNames.apply("select id as order_id, amount from orders", fields,
                SqlFieldDisplayNamesTest::columns);
        assertEquals(List.of("order_id", "订单金额"), fields.stream().map(TableField::getName).toList());
        assertEquals(List.of("id", "amount"), fields.stream().map(TableField::getOriginName).toList());
    }

    @Test void qualifiedJoinUsesCorrectSource() throws Exception {
        check("select a.id, b.id, b.name, amount from orders a join users b on a.id=b.id",
                List.of("订单编号", "用户编号", "客户名称", "订单金额"), "id", "id", "name", "amount");
        check("select a.*, b.name from orders a join users b on a.id=b.id",
                List.of("订单编号", "订单金额", "note", "客户名称"), "id", "amount", "note", "name");
    }
    @Test void repeatedPhysicalTableLoadedOnlyOnce() throws Exception {
        var count = new AtomicInteger();
        var fields = result("id", "amount");
        SqlFieldDisplayNames.apply("select a.id,b.amount from orders a join orders b on a.id=b.id", fields, ref -> {
            count.incrementAndGet();
            return columns(ref);
        });
        assertEquals(1, count.get());
        assertEquals(List.of("订单编号", "订单金额"), fields.stream().map(TableField::getName).toList());
    }
    @Test void expressionsAndAmbiguousColumnsDoNotInherit() throws Exception {
        check("select id+1, sum(amount) as total, id from orders", List.of("id+1","total","订单编号"), "id+1","total","id");
        check("select id from orders a join users b on a.id=b.id", List.of("id"), "id");
        check("select * from orders a join users b using(id)", List.of("id","amount","note","name"), "id","amount","note","name");
    }
    @Test void nestedSelectAndCtePreserveProvenance() throws Exception {
        check("select q.id,q.total from (select id,amount as total from orders) q", List.of("订单编号","total"), "id","total");
        check("with q as (select id,amount from orders) select q.* from q", List.of("订单编号","订单金额"), "id","amount");
        check("with orders as (select id from users) select id from orders", List.of("用户编号"), "id");
    }
    @Test void unknownShapeAndUnionKeepResultNames() throws Exception {
        check("select * from orders", List.of("amount","id","note"), "amount","id","note");
        check("select id from orders union all select id from users", List.of("id"), "id");
        check("select id from missing_table", List.of("id"), "id");
    }
    @Test void physicalTableSchemaIsNotReplacedByAlias() throws Exception {
        var refs = new ArrayList<SqlFieldDisplayNames.TableRef>();
        var fields = result("id");
        SqlFieldDisplayNames.apply("select a.id from analytics.orders a", fields, ref -> {
            refs.add(ref);
            return columns(ref);
        });
        assertEquals(List.of(new SqlFieldDisplayNames.TableRef(null,"analytics","orders")), refs);
        assertEquals("订单编号", fields.getFirst().getName());
    }

    @Test void realJdbcMetadataReadsChineseRemarks() throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:h2:mem:sql-field-comments;DATABASE_TO_UPPER=FALSE");
             var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE orders(id INT COMMENT '订单编号', amount DECIMAL COMMENT '订单金额', note VARCHAR(20))");
            var source = new DatasourceSchemaDTO();
            source.setType("h2");
            source.setConfiguration("{}");
            var fields = result("id","amount","note");
            SqlFieldDisplayNames.apply("select * from orders", fields,
                    table -> CalciteProvider.jdbcColumnComments(connection, source, table));
            assertEquals(List.of("订单编号","订单金额","note"), fields.stream().map(TableField::getName).toList());
        }
    }

    @Test void mysqlMetadataUsesBoundIdentifiersAndOneQueryPerTable() throws Exception {
        var connection = org.mockito.Mockito.mock(java.sql.Connection.class);
        var statement = org.mockito.Mockito.mock(java.sql.PreparedStatement.class);
        var rows = org.mockito.Mockito.mock(java.sql.ResultSet.class);
        org.mockito.Mockito.when(connection.prepareStatement(org.mockito.ArgumentMatchers.anyString())).thenReturn(statement);
        org.mockito.Mockito.when(statement.executeQuery()).thenReturn(rows);
        org.mockito.Mockito.when(rows.next()).thenReturn(true,true,false);
        org.mockito.Mockito.when(rows.getString(1)).thenReturn("dw");
        org.mockito.Mockito.when(rows.getString(2)).thenReturn("orders");
        org.mockito.Mockito.when(rows.getString(3)).thenReturn("id","amount");
        org.mockito.Mockito.when(rows.getString(4)).thenReturn("订单编号","订单金额");
        var fields = result("id","amount");
        SqlFieldDisplayNames.apply("select id,amount from orders",fields,
                ref -> CalciteProvider.mysqlColumnComments(connection,"dw",ref));
        assertEquals(List.of("订单编号","订单金额"),fields.stream().map(TableField::getName).toList());
        org.mockito.Mockito.verify(statement).setString(1,"dw");
        org.mockito.Mockito.verify(statement).setString(2,"orders");
        org.mockito.Mockito.verify(statement).executeQuery();
    }
    @Test void starRocksDefaultCatalogIsResolvedWithoutQueryingExternalCatalogs() throws Exception {
        var connection = org.mockito.Mockito.mock(java.sql.Connection.class);
        var statement = org.mockito.Mockito.mock(java.sql.PreparedStatement.class);
        var rows = org.mockito.Mockito.mock(java.sql.ResultSet.class);
        org.mockito.Mockito.when(connection.prepareStatement(org.mockito.ArgumentMatchers.anyString())).thenReturn(statement);
        org.mockito.Mockito.when(statement.executeQuery()).thenReturn(rows);
        org.mockito.Mockito.when(rows.next()).thenReturn(true,false);
        org.mockito.Mockito.when(rows.getString(1)).thenReturn("dw");
        org.mockito.Mockito.when(rows.getString(2)).thenReturn("orders");
        org.mockito.Mockito.when(rows.getString(3)).thenReturn("id");
        org.mockito.Mockito.when(rows.getString(4)).thenReturn("订单编号");
        assertEquals(List.of(col("id", "订单编号")), CalciteProvider.starRocksColumnComments(
                connection, "default_catalog.dw", new SqlFieldDisplayNames.TableRef("default_catalog", "dw", "orders")));
        org.mockito.Mockito.verify(statement).setString(1, "dw");
        assertTrue(CalciteProvider.starRocksColumnComments(connection, "external.dw",
                new SqlFieldDisplayNames.TableRef(null, null, "orders")).isEmpty());
        assertTrue(CalciteProvider.starRocksColumnComments(connection, "dw",
                new SqlFieldDisplayNames.TableRef("external", "dw", "orders")).isEmpty());
        org.mockito.Mockito.verify(statement).executeQuery();
    }

    @Test void failedMetadataCannotPartiallyChangeOutput() {
        var fields = result("id","name");
        assertThrows(java.sql.SQLException.class, () ->
                SqlFieldDisplayNames.apply("select a.id,b.name from orders a join users b on a.id=b.id",
                        fields, ref -> {
                            if ("users".equals(ref.name())) throw new java.sql.SQLException("metadata unavailable");
                            return columns(ref);
                        }));
        assertEquals(List.of("id","name"), fields.stream().map(TableField::getName).toList());
    }
}
