package io.dataease.datasource.provider;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class JdbcNetworkOptionsTest {
    @Test void extractsDatabaseForDirectAndFailoverConnections() {
        assertEquals("catalog.sales", JdbcNetworkOptions.databaseName("hostName", "catalog.sales", null));
        assertEquals("sales", JdbcNetworkOptions.databaseName("jdbcUrl", null, "jdbc:mysql://fe/sales"));
        assertEquals("catalog.sales", JdbcNetworkOptions.databaseName("jdbcUrl", null,
                "jdbc:mariadb:sequential://fe1:9030,fe2:9030/catalog.sales?connectTimeout=5000"));
        assertThrows(IllegalArgumentException.class,
                () -> JdbcNetworkOptions.databaseName("jdbcUrl", null, "jdbc:mariadb://fe?password=secret"));
    }

    @Test void keepsExplicitTimeoutsAndAddsDefaults() {
        String url = JdbcNetworkOptions.apply("jdbc:mariadb://fe:9030/db?connectTimeout=8000&socketTimeout=90000", 30, false);
        assertTrue(url.contains("connectTimeout=8000"));
        assertFalse(url.contains("connectTimeout=5000"));
        assertTrue(url.contains("socketTimeout=90000"));
        assertTrue(url.contains("tcpKeepAlive=true"));
        assertTrue(url.contains("transactionReplay=false"));
    }

    @Test void supportsExplicitSequentialFeUrlWithoutEnablingReplay() {
        String url = JdbcNetworkOptions.apply("jdbc:mariadb:sequential://fe1:9030,fe2:9030/db", 120, false);
        assertTrue(url.startsWith("jdbc:mariadb:sequential://fe1:9030,fe2:9030/db?"));
        assertTrue(url.contains("socketTimeout=135000"));
        assertThrows(IllegalArgumentException.class, () -> JdbcNetworkOptions.apply(url, 120, true));
        assertThrows(IllegalArgumentException.class, () -> JdbcNetworkOptions.apply(url + "&transactionReplay=true", 120, false));
        assertThrows(IllegalArgumentException.class, () -> JdbcNetworkOptions.apply("jdbc:mariadb://fe/db?autoReconnect=true", 30, false));
        assertThrows(IllegalArgumentException.class, () -> JdbcNetworkOptions.apply("jdbc:mariadb:loadbalance://fe1,fe2/db", 30, false));
    }
}
