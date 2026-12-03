package io.dataease.enterprise.service;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class SysVariableScopeTest {
    @Test void strictTimeParsingAndRange(){
        var start=SysVariableService.parseTime("2026-02-28 00:00:00");
        var end=SysVariableService.parseTime("2026-02-28 23:59:59");
        assertDoesNotThrow(()->SysVariableService.validateTimeRange(start,end));
        assertDoesNotThrow(()->SysVariableService.validateTimeRange(start,start));
        assertThrows(IllegalArgumentException.class,()->SysVariableService.validateTimeRange(end,start));
        assertThrows(IllegalArgumentException.class,()->SysVariableService.parseTime("2026-02-30 00:00:00"));
        assertThrows(IllegalArgumentException.class,()->SysVariableService.parseTime("2026-02-28 24:00:00"));
        assertThrows(IllegalArgumentException.class,()->SysVariableService.parseTime("not-a-date"));
    }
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
