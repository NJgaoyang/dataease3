package io.dataease.dataset.manage;

import io.dataease.ai.support.AiErrors;
import io.dataease.api.ai.conversation.AiReportPlan.Filter;
import io.dataease.api.dataset.union.DatasetGroupInfoDTO;
import io.dataease.api.dataset.union.UnionDTO;
import io.dataease.api.permissions.dataset.dto.DataSetRowPermissionsTreeDTO;
import io.dataease.constant.AuthEnum;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.enterprise.security.VisualizationResourceGuard;
import io.dataease.enterprise.service.ResourceAuthorizationService;
import io.dataease.extensions.datasource.dto.*;
import io.dataease.extensions.datasource.factory.ProviderFactory;
import io.dataease.extensions.datasource.provider.Provider;
import io.dataease.extensions.view.dto.DatasetRowPermissionsTreeItem;
import io.dataease.extensions.view.dto.DatasetRowPermissionsTreeObj;
import io.dataease.testutil.MessageSourceTestSupport;
import org.junit.jupiter.api.Test;
import java.sql.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DatasetAuthorizedJoinQueryTest extends MessageSourceTestSupport {
    static DatasetTableFieldDTO field(long id,long dataset,String alias){
        var f=new DatasetTableFieldDTO();f.setId(id);f.setDatasetGroupId(dataset);f.setName(alias);
        f.setOriginName(alias);f.setDataeaseName(alias);f.setDeType(0);f.setDeExtractType(0);f.setExtField(0);f.setChecked(true);
        return f;
    }
    static DatasetGroupInfoDTO dataset(long id,List<DatasetTableFieldDTO> fields){
        var dto=new DatasetGroupInfoDTO();dto.setId(id);dto.setNodeType("dataset");dto.setIsCross(false);dto.setAllFields(fields);
        var table=new DatasetTableDTO();table.setType("db");
        var node=new UnionDTO();node.setCurrentDs(table);dto.setUnion(List.of(node));return dto;
    }
    static DataSetRowPermissionsTreeDTO rule(DatasetTableFieldDTO f,String value){
        var item=new DatasetRowPermissionsTreeItem();item.setType("item");item.setField(f);item.setFieldId(f.getId());
        item.setFilterType("logic");item.setTerm("eq");item.setValue(value);
        var tree=new DatasetRowPermissionsTreeObj();tree.setLogic("and");tree.setItems(List.of(item));
        var rule=new DataSetRowPermissionsTreeDTO();rule.setAuthTargetType("user");rule.setTree(tree);return rule;
    }
    @Test void bothSidesApplyNativePolicyBeforeLeftJoinAndKeepDuplicateRows() throws Exception{
        var datasets=mock(DatasetQueryManage.class);var compiler=mock(DatasetSqlCompiler.class);
        var permissions=mock(PermissionManage.class);var guard=mock(VisualizationResourceGuard.class);
        var auth=mock(ResourceAuthorizationService.class);
        var join=new DatasetAuthorizedJoinQuery(datasets,compiler,permissions,guard,auth);
        var l=List.of(field(101,19,"k"),field(102,19,"v"),field(103,19,"tenant"));
        var r=List.of(field(201,20,"k"),field(202,20,"v"),field(203,20,"tenant"));
        when(datasets.getForCount(19L)).thenReturn(dataset(19,l));when(datasets.getForCount(20L)).thenReturn(dataset(20,r));
        var source=new DatasourceSchemaDTO();source.setType("StarRocks");source.setId(9L);source.setConfiguration("{}");source.setSchemaAlias("unused");
        when(compiler.getUnionSQLForStoredDataset(19L,null)).thenReturn(Map.of("sql","SELECT k,v,tenant FROM orders","dsMap",Map.of(9L,source),"field",l,"tableFieldWithValues",List.of()));
        when(compiler.getUnionSQLForStoredDataset(20L,null)).thenReturn(Map.of("sql","SELECT k,v,tenant FROM products","dsMap",Map.of(9L,source),"field",r,"tableFieldWithValues",List.of()));
        when(permissions.filterColumnPermissions(eq(l),anyMap(),eq(19L),isNull())).thenReturn(l.subList(0,2));
        when(permissions.filterColumnPermissions(eq(r),anyMap(),eq(20L),isNull())).thenReturn(r.subList(0,2));
        when(permissions.getRowPermissionsTree(19L,null)).thenReturn(List.of(rule(l.getLast(),"A")));
        when(permissions.getRowPermissionsTree(20L,null)).thenReturn(List.of(rule(r.getLast(),"B")));
        var provider=mock(Provider.class,CALLS_REAL_METHODS);
        // Only JDBC connection/metadata retrieval is mocked; actual native dialect + row filter compiler runs.
        doReturn(null).when(provider).getConnection(any());
        var left=new DatasetAuthorizedJoinQuery.Side(19L,List.of(101L,102L),List.of());
        var right=new DatasetAuthorizedJoinQuery.Side(20L,List.of(201L,202L),List.of());
        try(var identities=mockStatic(EnterpriseIdentityContext.class);var providers=mockStatic(ProviderFactory.class);
            var db=DriverManager.getConnection("jdbc:h2:mem:join_policy_"+UUID.randomUUID()+";MODE=MySQL")){
            identities.when(EnterpriseIdentityContext::requireVerifiedActor).thenReturn(new EnterpriseIdentityContext.Identity(1L,2L,false,false,"session",true));
            providers.when(()->ProviderFactory.getProvider("StarRocks")).thenReturn(provider);
            try(var sql=db.createStatement()){
                sql.execute("CREATE TABLE orders(k VARCHAR(20),v VARCHAR(20),tenant VARCHAR(20))");
                sql.execute("CREATE TABLE products(k VARCHAR(20),v VARCHAR(20),tenant VARCHAR(20))");
                sql.execute("INSERT INTO orders VALUES ('x','left1','A'),('x','left2','A'),('y','unmatched','A'),('x','denied','B'),(NULL,'nullkey','A')");
                sql.execute("INSERT INTO products VALUES ('x','right1','B'),('x','right2','B'),('y','denied','A'),(NULL,'nullright','B')");
                var a=join.compile(left);var b=join.compile(right);
                var query=DatasetAuthorizedJoinQuery.joinSql(a,b,"left");
                try(var rows=sql.executeQuery(query)){
                    var values=new ArrayList<String>();
                    while(rows.next())values.add(rows.getString(2)+":"+rows.getString(4));
                    assertEquals(6,values.size());
                    assertTrue(values.containsAll(List.of("left1:right1","left1:right2","left2:right1","left2:right2","unmatched:null","nullkey:null")));
                    assertTrue(values.stream().noneMatch(v->v.contains("denied")));
                }
                try(var rows=sql.executeQuery(DatasetAuthorizedJoinQuery.joinSql(a,b,"inner"))){
                    int count=0;while(rows.next())count++;assertEquals(4,count);
                }
                var filtered=join.compile(new DatasetAuthorizedJoinQuery.Side(19L,List.of(101L,102L),List.of(new Filter("102","eq","left1"))));
                try(var rows=sql.executeQuery(DatasetAuthorizedJoinQuery.joinSql(filtered,b,"inner"))){
                    int count=0;while(rows.next())count++;assertEquals(2,count);
                }
                assertThrows(AiErrors.Failure.class,()->join.compile(new DatasetAuthorizedJoinQuery.Side(19L,List.of(101L,103L),List.of())));
                assertThrows(AiErrors.Failure.class,()->join.compile(new DatasetAuthorizedJoinQuery.Side(19L,List.of(101L),List.of(new Filter("103","eq","A")))));
                assertThrows(AiErrors.Failure.class,()->join.compile(new DatasetAuthorizedJoinQuery.Side(19L,List.of(101L),List.of(new Filter("102","eq","x' OR 1=1")))));
                assertThrows(AiErrors.Failure.class,()->DatasetAuthorizedJoinQuery.joinSql(a,new DatasetAuthorizedJoinQuery.Compiled(10L,b.sources(),b.sql(),b.columns(),b.keyType()),"inner"));
                doThrow(AiErrors.error("forbidden")).when(guard).dataset(20L,AuthEnum.USER);
                assertThrows(AiErrors.Failure.class,()->join.query(left,right,"left",()->{}));
                verify(provider,never()).fetchResultField(any());
            }
        }
    }
    @Test void rejectsUnsafeIdentifiersAndLiteralOperators(){
        assertEquals("`f_a`",DatasetAuthorizedJoinQuery.quote("f_a"));
        assertThrows(AiErrors.Failure.class,()->DatasetAuthorizedJoinQuery.quote("f` OR 1=1"));
        assertThrows(AiErrors.Failure.class,()->DatasetAuthorizedJoinQuery.literal(0,new Filter("1","eq","a'")));
        assertThrows(AiErrors.Failure.class,()->DatasetAuthorizedJoinQuery.literal(0,new Filter("1","lt","a")));
        assertEquals(">= -123.01",DatasetAuthorizedJoinQuery.literal(3,new Filter("1","ge","-123.01")));
    }
}
