package io.dataease.enterprise.service;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class LineageServiceTest {
    @Test void parsesJoinAndSubquery() throws Exception {
        assertEquals(List.of("ads_orders","dim_city"),LineageService.sqlTables(
                "SELECT o.id FROM ads_orders o JOIN (SELECT id FROM dim_city) c ON c.id=o.city_id"));
    }
    @Test void preservesQualifiedTableNamesForReverseLookup() throws Exception {
        assertEquals(List.of("analytics.orders"), LineageService.sqlTables("SELECT id FROM analytics.orders"));
        assertFalse(LineageService.sqlTables("SELECT id FROM other.orders").contains("analytics.orders"));
    }
    @Test void extractsExplicitFieldAndGroupReferences(){
        assertEquals(java.util.Set.of(12L,34L),LineageService.explicitFieldReferences(2,"SUM([12])+[34]+[12]"));
        assertEquals(java.util.Set.of(12L),LineageService.explicitFieldReferences(3,"12"));
        assertTrue(LineageService.isSingleFieldReference("[12]"));
        assertFalse(LineageService.isSingleFieldReference("SUM([12])"));
    }
    @Test void doesNotInventUnknownExpressionDependencies(){
        assertTrue(LineageService.explicitFieldReferences(2,"SUM(raw_column)").isEmpty());
        assertTrue(LineageService.explicitFieldReferences(2,"[12]+[param]").isEmpty());
        assertTrue(LineageService.explicitFieldReferences(1,"column_name").isEmpty());
    }
    @Test void rejectsDynamicAndNonSelectSql() {
        assertThrows(IllegalArgumentException.class,()->LineageService.sqlTables("SELECT * FROM ${table}"));
        assertThrows(IllegalArgumentException.class,()->LineageService.sqlTables("DELETE FROM ads_orders"));
    }

    @Test void staticTableReferencesSurviveScalarTemplateParameters()throws Exception{
        assertEquals(List.of("orders"),LineageService.sqlTables("select amount from orders where id = ${id}"));
        assertEquals(List.of("orders"),LineageService.sqlTables("select amount from orders where id IN ($f2cde[123])"));
        assertEquals(List.of("orders"),LineageService.sqlTables("select amount from orders where id = '${id}'"));
        assertThrows(IllegalArgumentException.class,()->LineageService.sqlTables("select id from orders_${suffix}"));
        assertThrows(IllegalArgumentException.class,()->LineageService.sqlTables("select id from orders where id = ${id}x"));
        assertThrows(IllegalArgumentException.class,()->LineageService.sqlTables("select id from orders $DE_PARAM{where id=$[id]}"));
    }

    @Test void boundedOptionalPredicatesRetainStaticTableNames()throws Exception{
        assertEquals(List.of("orders"),LineageService.sqlTables("select id from orders where $DE_PARAM{amount >= $[min]}"));
        assertEquals(List.of("orders"),LineageService.sqlTables("select id from orders where $DE_PARAM{id in ($f2cde[12])}"));
        assertThrows(IllegalArgumentException.class,()->LineageService.sqlTables("select id from $DE_PARAM{orders}"));
        assertThrows(IllegalArgumentException.class,()->LineageService.sqlTables("select id from orders where $DE_PARAM{id=$[x] or 1=1}"));
    }

    @Test void composedOptionalPredicatesCannotIntroduceSqlFragments()throws Exception{
        assertEquals(List.of("orders"),LineageService.sqlTables("select id from orders where $DE_PARAM{(id=$[id]) AND (amount between $[lo] and $[hi])}"));
        assertThrows(IllegalArgumentException.class,()->LineageService.sqlTables("select id from orders where $DE_PARAM{(id=$[id]) OR (1=1)}"));
        assertThrows(IllegalArgumentException.class,()->LineageService.sqlTables("select id from orders where $DE_PARAM{(id=$[id]) OR (id in (select id from private_table))}"));
    }
}
