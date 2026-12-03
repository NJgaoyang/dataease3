package io.dataease.commons.utils;

import io.dataease.api.permissions.user.vo.UserFormVO;
import io.dataease.exception.DEException;
import io.dataease.extensions.datasource.dto.DatasourceSchemaDTO;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SystemVariableSqlSafetyTest {
    @Test
    void missingSystemVariableCannotBecomeOptionalPredicate() {
        var user = new UserFormVO();
        var source = new DatasourceSchemaDTO();
        source.setType("mysql");
        var sources = Map.of(1L, source);
        assertThrows(DEException.class, () -> new SqlparserUtils()
                .handleVariableDefaultValueWithPreparedParams(
                        "SELECT * FROM orders WHERE owner = '$f2cde[sysParams.userId]'",
                        "", false, true, List.of(), false, sources, null, user));
        assertThrows(DEException.class, () -> new DeSqlparserUtils()
                .handleVariableDefaultValueWithPreparedParams(
                        "SELECT * FROM orders WHERE $DE_PARAM{owner = '$f2cde[sysParams.userId]'}",
                        "", false, true, List.of(), false, sources, null, user));
    }

    @Test
    void rejectsRemovedAndUnresolvedSystemPredicates() {
        assertThrows(DEException.class, () ->
                SqlparserUtils.requireSystemConditionsRetained("SELECT * FROM orders WHERE 'DE-BI'='DE-BI'"));
        assertThrows(DEException.class, () ->
                SqlparserUtils.requireSystemConditionsRetained("SELECT * FROM orders WHERE owner = DeSysParams_sysParams.userId"));
        assertDoesNotThrow(() ->
                SqlparserUtils.requireSystemConditionsRetained("SELECT * FROM orders WHERE owner = 'DE_BIND_0'"));
    }
}
