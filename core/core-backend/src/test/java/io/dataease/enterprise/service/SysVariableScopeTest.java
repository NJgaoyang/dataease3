package io.dataease.enterprise.service;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class SysVariableScopeTest {
    @Test void exactActiveOrganizationOverridesGlobal(){
        var global=new SysVariableService.ScopeValue(List.of("1"),null);
        var org=new SysVariableService.ScopeValue(List.of("2"),null);
        var config=new SysVariableService.ScopeConfig(global,Map.of("10",org));
        assertEquals(org,SysVariableService.chooseScope(config,10L));
        assertEquals(global,SysVariableService.chooseScope(config,11L));
        assertEquals(global,SysVariableService.chooseScope(config,null));
    }
    @Test void noGlobalValueDoesNotBorrowAnotherOrganization(){
        var org=new SysVariableService.ScopeValue(List.of("2"),null);
        var config=new SysVariableService.ScopeConfig(null,Map.of("10",org));
        assertNull(SysVariableService.chooseScope(config,11L));
    }
}
