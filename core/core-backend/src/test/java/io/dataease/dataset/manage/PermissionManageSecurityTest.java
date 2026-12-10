package io.dataease.dataset.manage;

import io.dataease.engine.constant.ExtFieldConstant;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import io.dataease.extensions.view.dto.ColumnPermissionItem;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class PermissionManageSecurityTest extends io.dataease.testutil.MessageSourceTestSupport {
    private DatasetTableFieldDTO field(long id,int kind,String origin){
        var field=new DatasetTableFieldDTO();
        field.setId(id);field.setDatasetGroupId(10L);field.setExtField(kind);
        field.setOriginName(origin);field.setDataeaseName("f"+id);
        return field;
    }

    @Test void exportFilterRejectsHiddenFieldInsideNestedTree(){
        var item=new io.dataease.extensions.view.dto.DatasetRowPermissionsTreeItem();
        item.setType("item"); item.setFieldId(2L);
        var inner=new io.dataease.extensions.view.dto.DatasetRowPermissionsTreeObj();
        inner.setItems(List.of(item));
        var branch=new io.dataease.extensions.view.dto.DatasetRowPermissionsTreeItem();
        branch.setType("tree"); branch.setSubTree(inner);
        var root=new io.dataease.extensions.view.dto.DatasetRowPermissionsTreeObj();
        root.setItems(List.of(branch));
        assertThrows(io.dataease.exception.DEException.class,
                ()->PermissionManage.requireExportFilterFields(root,Set.of(1L)));
        assertDoesNotThrow(()->PermissionManage.requireExportFilterFields(root,Set.of(2L)));
    }

    @Test void blockedSourceCannotBeExposedByDerivedField(){
        var copy=field(2L,ExtFieldConstant.EXT_CALC,"[1]");
        assertFalse(PermissionManage.safeDerivedField(copy,Map.of(),new HashMap<>(),new HashSet<>()));
    }
    @Test void directReferenceInheritsMask(){
        var source=field(1L,ExtFieldConstant.EXT_NORMAL,"city");
        var copy=field(2L,ExtFieldConstant.EXT_CALC,"[1]");
        var mask=new ColumnPermissionItem();
        Map<String,ColumnPermissionItem> masks=new HashMap<>();
        masks.put("f1",mask);
        assertTrue(PermissionManage.safeDerivedField(copy,Map.of("1",source),masks,new HashSet<>()));
        assertSame(mask,masks.get("f2"));
    }
    @Test void verifiedArithmeticMayUseReadableUnmaskedFields(){
        var a=field(1L,ExtFieldConstant.EXT_NORMAL,"amount");
        var b=field(2L,ExtFieldConstant.EXT_NORMAL,"refund");
        var calc=field(3L,ExtFieldConstant.EXT_CALC,"ROUND(([1]-[2])/2, 2)");
        var sources=Map.of("1",a,"2",b);
        assertTrue(PermissionManage.safeDerivedField(calc,sources,new HashMap<>(),new HashSet<>()));
        assertFalse(PermissionManage.safeDerivedField(calc,Map.of("1",a),new HashMap<>(),new HashSet<>()));
        var masks=new HashMap<String,ColumnPermissionItem>();
        masks.put("f2",new ColumnPermissionItem());
        assertFalse(PermissionManage.safeDerivedField(calc,sources,masks,new HashSet<>()));
    }
    @Test void caseChecksEveryConditionAndResultField(){
        var a=field(1L,ExtFieldConstant.EXT_NORMAL,"amount");
        var b=field(2L,ExtFieldConstant.EXT_NORMAL,"refund");
        var c=field(3L,ExtFieldConstant.EXT_NORMAL,"flag");
        var calc=field(4L,ExtFieldConstant.EXT_CALC,
                "CASE WHEN [3] = 1 AND [1] > 0 THEN [1]-[2] ELSE NULL END");
        var sources=Map.of("1",a,"2",b,"3",c);
        assertTrue(PermissionManage.safeDerivedField(calc,sources,new HashMap<>(),new HashSet<>()));
        assertFalse(PermissionManage.safeDerivedField(calc,Map.of("1",a,"2",b),new HashMap<>(),new HashSet<>()));
        var masks=new HashMap<String,ColumnPermissionItem>();
        masks.put("f3",new ColumnPermissionItem());
        assertFalse(PermissionManage.safeDerivedField(calc,sources,masks,new HashSet<>()));
    }
    @Test void parsesNestedAndSimpleCase(){
        var expression=io.dataease.engine.utils.VerifiedFieldExpression.parse(
                "CASE [1] WHEN 1 THEN CASE WHEN [2] IS NOT NULL THEN [3] ELSE 0 END ELSE [4] END").orElseThrow();
        assertEquals(Set.of(1L,2L,3L,4L),expression.fieldIds());
        assertFalse(expression.directReference());
    }
    @Test void rejectsUnverifiedCaseExpressions(){
        for(String expression:List.of("CASE WHEN secret=1 THEN [1] END",
                "CASE WHEN [1] IN (SELECT id FROM t) THEN 1 END",
                "CASE WHEN [1] = 1 THEN [2] ELSE SLEEP(1) END",
                "CASE WHEN [1] = 1 THEN [2] END UNION SELECT 1",
                "CASE WHEN [1] = 1 THEN [2]","CASE WHEN [1] = 1THEN [2] END"))
            assertTrue(io.dataease.engine.utils.VerifiedFieldExpression.parse(expression).isEmpty(),expression);
    }
    @Test void windowDependenciesIncludePartitionAndOrderFields(){
        var expression=io.dataease.engine.utils.VerifiedFieldExpression.parse(
                "SUM([1]) OVER (PARTITION BY [2] ORDER BY [3] DESC ROWS BETWEEN 6 PRECEDING AND CURRENT ROW)").orElseThrow();
        assertEquals(Set.of(1L,2L,3L),expression.fieldIds());
        assertFalse(expression.directReference());
        assertEquals(Set.of(2L,3L),io.dataease.engine.utils.VerifiedFieldExpression.parse(
                "ROW_NUMBER() OVER (PARTITION BY [2] ORDER BY [3])").orElseThrow().fieldIds());
        var a=field(1L,ExtFieldConstant.EXT_NORMAL,"amount");
        var b=field(2L,ExtFieldConstant.EXT_NORMAL,"region");
        var c=field(3L,ExtFieldConstant.EXT_NORMAL,"date");
        var calc=field(4L,ExtFieldConstant.EXT_CALC,"SUM([1]) OVER (PARTITION BY [2] ORDER BY [3])");
        assertTrue(PermissionManage.safeDerivedField(calc,Map.of("1",a,"2",b,"3",c),new HashMap<>(),new HashSet<>()));
        assertFalse(PermissionManage.safeDerivedField(calc,Map.of("1",a,"3",c),new HashMap<>(),new HashSet<>()));
        var masks=new HashMap<String,ColumnPermissionItem>();
        masks.put("f3",new ColumnPermissionItem());
        assertFalse(PermissionManage.safeDerivedField(calc,Map.of("1",a,"2",b,"3",c),masks,new HashSet<>()));
    }
    @Test void unverifiedWindowsFailClosed(){
        for(String expression:List.of("SUM([1]) OVER w","ROW_NUMBER()","SUM([1]) OVER (PARTITION BY secret)",
                "SUM([1]) OVER (ORDER BY [2] RANGE BETWEEN 1 PRECEDING AND CURRENT ROW)",
                "SUM([1]) OVER (ROWS BETWEEN (SELECT 1) PRECEDING AND CURRENT ROW)",
                "ABS([1]) OVER ()","SUM([1]) OVER () UNION SELECT 1"))
            assertTrue(io.dataease.engine.utils.VerifiedFieldExpression.parse(expression).isEmpty(),expression);
    }
    @Test void rejectsUnsupportedSqlTokens(){
        for(String expression:List.of("[1] + secret","[1] --comment","[1] /*x*/","(select 1)","SUM([1]) UNION SELECT 1","[1];SELECT 1","[param]","SLEEP(1)","ROUND([1],2,3)","ABS([1],2)","[01]"))
            assertTrue(io.dataease.engine.utils.VerifiedFieldExpression.parse(expression).isEmpty(),expression);
    }
    @Test void arbitrarySqlAndCyclesAreDeniedUnderRestrictions(){
        var raw=field(2L,ExtFieldConstant.EXT_CALC,"SUM(secret)");
        assertFalse(PermissionManage.safeDerivedField(raw,Map.of(),new HashMap<>(),new HashSet<>()));
        var cycle=field(3L,ExtFieldConstant.EXT_CALC,"[3]");
        assertFalse(PermissionManage.safeDerivedField(cycle,Map.of("3",cycle),new HashMap<>(),new HashSet<>()));
    }

    @Test void extendedExpressionsTrackAllDependencies(){
        var expr=io.dataease.engine.utils.VerifiedFieldExpression.parse(
            "IF([1] BETWEEN [2] AND [3], CONCAT([4], '西安'), CAST([5] AS VARCHAR(64)))").orElseThrow();
        assertEquals(Set.of(1L,2L,3L,4L,5L),expr.fieldIds());
        assertEquals(Set.of(1L,2L,3L),io.dataease.engine.utils.VerifiedFieldExpression.parse(
            "CASE WHEN [1] NOT IN ([2], '无') THEN DATE_FORMAT([3], '%Y-%m-%d') ELSE '无' END").orElseThrow().fieldIds());
        assertEquals(Set.of(1L,2L,3L),io.dataease.engine.utils.VerifiedFieldExpression.parse(
            "LAG([1], 1, 0) OVER (PARTITION BY [2] ORDER BY [3])").orElseThrow().fieldIds());
        assertEquals(Set.of(1L),io.dataease.engine.utils.VerifiedFieldExpression.parse(
            "COUNT(DISTINCT [1])").orElseThrow().fieldIds());
    }
    @Test void extendedExpressionsFailClosed(){
        for(String expression:List.of("CONCAT([1], '[2]')","CONCAT([1], 'a\\\\b')",
            "CONCAT([1], 'a''b')","CAST([1] AS DECIMAL(10,11))",
            "CAST([1] AS arbitrary_type)","CASE WHEN [1] IN (SELECT 1) THEN 1 END",
            "LAG([1])","COUNT(DISTINCT [1]) OVER ()","IF(secret=1,[1],[2])"))
            assertTrue(io.dataease.engine.utils.VerifiedFieldExpression.parse(expression).isEmpty(),expression);
        var calc=field(4L,ExtFieldConstant.EXT_CALC,"IF([1] LIKE '西%', [2], [3])");
        var a=field(1L,ExtFieldConstant.EXT_NORMAL,"city");
        var b=field(2L,ExtFieldConstant.EXT_NORMAL,"amount");
        var d=field(3L,ExtFieldConstant.EXT_NORMAL,"refund");
        assertTrue(PermissionManage.safeDerivedField(calc,Map.of("1",a,"2",b,"3",d),new HashMap<>(),new HashSet<>()));
        assertFalse(PermissionManage.safeDerivedField(calc,Map.of("2",b,"3",d),new HashMap<>(),new HashSet<>()));
    }
    @Test void repeatedDependencyGraphHasTotalWorkLimit(){
        Map<String,DatasetTableFieldDTO> fields=new HashMap<>();
        fields.put("1",field(1,ExtFieldConstant.EXT_NORMAL,"amount"));
        for(int i=2;i<=20;i++)
            fields.put(String.valueOf(i),field(i,ExtFieldConstant.EXT_CALC,"["+(i-1)+"]+["+(i-1)+"]"));
        // Distinct dependencies are deduplicated by the parser; create a branching DAG.
        for(int i=3;i<=25;i++)
            fields.put(String.valueOf(i),field(i,ExtFieldConstant.EXT_CALC,"["+(i-1)+"]+["+(i-2)+"]"));
        assertFalse(PermissionManage.safeDerivedField(fields.get("25"),fields,new HashMap<>(),new HashSet<>()));
    }

    @Test void chartLocalCalculationInheritsAuthorizedDatasetScopeOnly() {
        var visible=field(1L,ExtFieldConstant.EXT_NORMAL,"region");
        var secret=field(2L,ExtFieldConstant.EXT_NORMAL,"secret");
        var calc=field(3L,ExtFieldConstant.EXT_CALC,"LENGTH([1])");
        calc.setDatasetGroupId(null); calc.setChartId(20L);
        assertTrue(PermissionManage.safeDerivedField(calc,Map.of("1",visible),new HashMap<>(),new HashSet<>(),10L));
        assertFalse(PermissionManage.safeDerivedField(calc,Map.of("1",visible),new HashMap<>(),new HashSet<>()));
        assertFalse(PermissionManage.safeDerivedField(calc,Map.of("1",visible),new HashMap<>(),new HashSet<>(),11L));
        calc.setOriginName("LENGTH([2])");
        assertFalse(PermissionManage.safeDerivedField(calc,Map.of("1",visible),new HashMap<>(),new HashSet<>(),10L));
        var masks=new HashMap<String,ColumnPermissionItem>();
        masks.put("f2",new ColumnPermissionItem());
        assertFalse(PermissionManage.safeDerivedField(calc,Map.of("2",secret),masks,new HashSet<>(),10L));
        var intermediate=field(4L,ExtFieldConstant.EXT_CALC,"LENGTH([1])");
        intermediate.setDatasetGroupId(null);intermediate.setChartId(20L);
        calc.setOriginName("[4]+1");
        var readable=Map.of("1",visible,"4",intermediate);
        assertTrue(PermissionManage.safeDerivedField(calc,readable,new HashMap<>(),new HashSet<>(),10L));
        intermediate.setChartId(21L);
        assertFalse(PermissionManage.safeDerivedField(calc,readable,new HashMap<>(),new HashSet<>(),10L));
        intermediate.setChartId(20L);intermediate.setDatasetGroupId(11L);
        assertFalse(PermissionManage.safeDerivedField(calc,readable,new HashMap<>(),new HashSet<>(),10L));
    }
}
