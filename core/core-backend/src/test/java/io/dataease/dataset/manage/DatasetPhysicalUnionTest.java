package io.dataease.dataset.manage;

import io.dataease.api.dataset.union.UnionDTO;
import io.dataease.extensions.datasource.dto.DatasetTableDTO;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class DatasetPhysicalUnionTest {
    private UnionDTO table(String type,UnionDTO... children) {
        var dto=new DatasetTableDTO();dto.setType(type);
        var union=new UnionDTO();union.setCurrentDs(dto);union.setChildrenDs(List.of(children));return union;
    }
    @Test void onlyPhysicalAndVariableFreeSqlTreesAreEligible() {
        assertTrue(DatasetSqlCompiler.stableStarRocksTables(List.of(table("db",table("db")))));
        assertFalse(DatasetSqlCompiler.stableStarRocksTables(List.of(table("db",table("sql")))));
        assertFalse(DatasetSqlCompiler.stableStarRocksTables(List.of(table("excel"))));
        assertFalse(DatasetSqlCompiler.stableStarRocksTables(List.of()));
        var staticSql=table("sql");
        staticSql.getCurrentDs().setInfo("{\"sql\":\""+java.util.Base64.getEncoder().encodeToString("SELECT * FROM sales".getBytes(java.nio.charset.StandardCharsets.UTF_8))+"\"}");
        assertTrue(DatasetSqlCompiler.stableStarRocksTables(List.of(staticSql)));
        staticSql.getCurrentDs().setInfo("{\"sql\":\""+java.util.Base64.getEncoder().encodeToString("SELECT * FROM sales WHERE owner=$f2cde[sysParams.userId]".getBytes(java.nio.charset.StandardCharsets.UTF_8))+"\"}");
        assertFalse(DatasetSqlCompiler.stableStarRocksTables(List.of(staticSql)));
    }
}
