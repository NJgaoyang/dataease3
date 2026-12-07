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
    @Test
    void administratorVariableIsDerivedOnlyFromVerifiedMatchingSession() {
        var user = new UserFormVO();
        user.setId(1L);
        user.setAccount("admin");
        try {
            io.dataease.enterprise.security.EnterpriseIdentityContext.clear();
            assertEquals("0",SystemAdminSqlVariable.value(user));
            io.dataease.enterprise.security.EnterpriseIdentityContext.set(
                    new io.dataease.enterprise.security.EnterpriseIdentityContext.Identity(1L,2L,true,false,"s",true));
            assertEquals("1",SystemAdminSqlVariable.value(user));
            user.setId(2L);
            assertEquals("0",SystemAdminSqlVariable.value(user));
            user.setId(1L);
            io.dataease.enterprise.security.EnterpriseIdentityContext.set(
                    new io.dataease.enterprise.security.EnterpriseIdentityContext.Identity(1L,2L,false,true,"s",true));
            assertEquals("0",SystemAdminSqlVariable.value(user));
            io.dataease.enterprise.security.EnterpriseIdentityContext.set(
                    new io.dataease.enterprise.security.EnterpriseIdentityContext.Identity(1L,2L,true,false,"s",false));
            assertEquals("0",SystemAdminSqlVariable.value(user));
        } finally {
            io.dataease.enterprise.security.EnterpriseIdentityContext.clear();
        }
    }

    @Test
    void explicitAdministratorPredicateUsesPreparedValueInSql() throws Exception {
        var user = new UserFormVO();
        user.setId(1L);
        user.setAccount("admin");
        var source = new DatasourceSchemaDTO();
        source.setType("mysql");
        var sources = Map.of(1L,source);
        try {
            for (boolean admin : new boolean[]{true,false}) {
                io.dataease.enterprise.security.EnterpriseIdentityContext.set(
                        new io.dataease.enterprise.security.EnterpriseIdentityContext.Identity(1L,2L,admin,false,"s",true));
                var result = new SqlparserUtils().handleVariableDefaultValueWithPreparedParams(
                        "SELECT * FROM orders WHERE (1 = $f2cde[sysParams.systemAdmin] OR owner = $f2cde[sysParams.userId])",
                        "",false,true,List.of(),false,sources,null,user);
                assertTrue(result.getSql().contains("?"));
                assertTrue(result.getSql().toUpperCase().contains(" OR "));
                assertTrue(result.getTableFieldWithValues().stream().anyMatch(binding ->
                        "sysParams.systemAdmin".equals(binding.getFiledName())
                                && Long.valueOf(admin ? 1L : 0L).equals(binding.getValue())));
                assertTrue(result.getTableFieldWithValues().stream().anyMatch(binding ->
                        "sysParams.userId".equals(binding.getFiledName()) && "admin".equals(binding.getValue())));
            }
        } finally {
            io.dataease.enterprise.security.EnterpriseIdentityContext.clear();
        }
    }
}
