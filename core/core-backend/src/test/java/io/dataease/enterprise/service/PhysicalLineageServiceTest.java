package io.dataease.enterprise.service;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class PhysicalLineageServiceTest {
    @Test void exactPhysicalNamesOnly() {
        var result=PhysicalLineageService.matchColumns(Set.of("order_id","city_id"),List.of(
                new PhysicalLineageService.SavedField("1","订单编号","order_id"),
                new PhysicalLineageService.SavedField("2","旧字段","removed_column"),
                new PhysicalLineageService.SavedField("3","不同大小写","CITY_ID")));
        assertEquals(List.of(new PhysicalLineageService.Mapping("order_id","1","订单编号")),result);
    }
}
