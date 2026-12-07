package io.dataease.datasource.manage;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.*;

class DemoJdbcUrlParserTest {
    @Test
    void mysqlUrlWithoutOptionalParametersOrPortIsSupported() {
        var parser = new EngineManage.MysqlJdbcUrlParser();
        var result = parser.parse("jdbc:mysql://127.0.0.1/dataease3", new MockEnvironment());
        assertNotNull(result);
        assertEquals("3306", result.get("port"));
        assertEquals("dataease3", result.get("dataBase"));
        assertEquals("", result.get("extraParams"));
        var configured = parser.parse("jdbc:mysql://127.0.0.1:3307/dataease3?sslMode=REQUIRED", new MockEnvironment());
        assertNotNull(configured);
        assertEquals("3307", configured.get("port"));
        assertEquals("sslMode=REQUIRED", configured.get("extraParams"));
    }

    @Test
    void mariadbUrlWithoutQueryIsSupported() {
        var result = new EngineManage.MariadbJdbcUrlParser()
                .parse("jdbc:mariadb://localhost:3307/dataease3", new MockEnvironment());
        assertNotNull(result);
        assertEquals("3307", result.get("port"));
        assertEquals("dataease3", result.get("dataBase"));
        assertEquals("", result.get("extraParams"));
    }
}
