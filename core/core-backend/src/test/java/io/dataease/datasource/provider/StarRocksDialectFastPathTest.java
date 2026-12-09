package io.dataease.datasource.provider;

import io.dataease.extensions.datasource.dto.DatasourceSchemaDTO;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class StarRocksDialectFastPathTest {
    @Test void fixedStarRocksDialectDoesNotRequireAConnectionOrVersion() {
        // No repository, pool, or datasource configuration is installed.
        var provider=new CalciteProvider();
        var source=new DatasourceSchemaDTO();
        source.setId(1L);
        source.setType("StarRocks");
        var sources=Map.of(1L,source);
        String sql="SELECT city, SUM(amount) FROM sales GROUP BY city ORDER BY city LIMIT 10";
        var expected=provider.transSqlDialect(sql,sources,true);
        assertEquals(expected,provider.transSqlDialect(sql,sources,false));
        assertEquals(expected,provider.transSqlDialect(sql,sources));
        assertTrue(expected.toUpperCase(java.util.Locale.ROOT).contains("SUM"));
    }
}
