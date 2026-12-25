package io.dataease.enterprise.alert;

import io.dataease.api.dataset.union.DatasetGroupInfoDTO;
import io.dataease.chart.charts.ChartHandlerManager;
import io.dataease.chart.charts.impl.table.TableNormalHandler;
import io.dataease.chart.dao.auto.mapper.CoreChartViewRepository;
import io.dataease.chart.manage.*;
import io.dataease.dao.auto.entity.CoreChartView;
import io.dataease.constant.AuthEnum;
import io.dataease.dao.auto.entity.DataVisualizationInfo;
import io.dataease.dataset.manage.DatasetGroupManage;
import io.dataease.dataset.manage.DatasetSQLManage;
import io.dataease.dataset.manage.DatasetTableFieldManage;
import io.dataease.dataset.manage.PermissionManage;
import io.dataease.enterprise.security.*;
import io.dataease.exception.DEException;
import io.dataease.extensions.datasource.dto.DatasourceRequest;
import io.dataease.extensions.datasource.dto.DatasourceSchemaDTO;
import io.dataease.extensions.datasource.factory.ProviderFactory;
import io.dataease.extensions.datasource.provider.Provider;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.extensions.view.dto.ChartViewFieldDTO;
import io.dataease.permission.util.V3UserUtil;
import io.dataease.system.manage.CorePermissionManage;
import io.dataease.testutil.MessageSourceTestSupport;
import org.junit.jupiter.api.*;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MetricAlertQueryTest extends MessageSourceTestSupport {
    private static ChartViewFieldDTO field(long id, String name, int type) {
        var f = new ChartViewFieldDTO();
        f.setId(id);
        f.setName(name);
        f.setOriginName(name);
        f.setDataeaseName(name);
        f.setDatasetGroupId(3L);
        f.setDeType(type);
        f.setDeExtractType(type);
        f.setType(type == 1 ? "date" : "INT");
        f.setSummary("sum");
        f.setGroupType(type == 1 ? "d" : "q");
        f.setExtField(0);
        f.setSort("none");
        return f;
    }

    @AfterEach void clearIdentity() {
        EnterpriseIdentityContext.clear();
        V3UserUtil.clear();
    }

    private static CoreChartView chart(long id, String title) {
        var view = new CoreChartView();
        view.setId(id);
        view.setTableId(3L);
        view.setTitle(title);
        view.setType("table-normal");
        return view;
    }

    @Test void chartChoicesFollowVisibleDashboardOrderAndKeepRealTitlesAndIds() {
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(1L, 2L, false, true, null, true));
        V3UserUtil.setUid(1L);
        var guard = mock(VisualizationResourceGuard.class);
        var dashboard = new DataVisualizationInfo();
        dashboard.setOrgId(2L);
        dashboard.setStatus(1);
        dashboard.setType("dashboard");
        dashboard.setComponentData("""
                [{"component":"DeTabs","tabHeading":{"enabled":true,"text":"用户"},"propValue":[
                  {"title":"在租用户统计","componentData":[{"component":"Group","propValue":[
                    {"component":"UserView","id":"1000000000000000002"},{"component":"UserView","id":2}]}]},
                  {"title":"用户日报统计","componentData":[{"component":"UserView","id":3},{"component":"UserView","id":4}]},
                  {"title":"隐藏","hidden":true,"componentData":[{"component":"UserView","id":5}]}
                ]},{"component":"UserView","id":6,"name":"电柜健康"},
                  {"component":"UserView","id":7,"dashboardHidden":true},{"component":"UserView","id":8},
                  {"component":"UserView","id":9},{"component":"UserView","id":10}]
                """);
        when(guard.canvas(4L, AuthEnum.EXPORT_VIEW)).thenReturn(dashboard);
        var repo = mock(CoreChartViewRepository.class);
        when(repo.findBySceneIdAndIdIn(eq(4L), anyCollection())).thenReturn(List.of(
                chart(3, "汇总表"), chart(1000000000000000002L, "汇总表"), chart(2, "趋势"),
                chart(4, "趋势"), chart(5, "隐藏"), chart(6, ""), chart(7, "隐藏"),
                chart(8, "收入统计"), chart(9, "订单"), chart(10, "订单")));
        var query = new AlertQuery(null, repo, guard, null, null, null, null);
        var options = query.charts(4L);
        assertEquals(List.of("在租用户统计", "用户 / 在租用户统计 / 趋势", "用户日报统计",
                "用户 / 用户日报统计 / 趋势", "电柜健康", "收入统计", "订单", "订单（2）"),
                options.stream().map(AlertQuery.Option::label).toList());
        assertEquals("1000000000000000002", options.getFirst().id());
        dashboard.setOrgId(9L);
        assertThrows(DEException.class, () -> query.charts(4L));
    }

    @Test void totalRatioUsesBothSumsDateAndOwnerAndRejectsMaskedInputs() throws Exception {
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(1L, 2L, false, true, null, true));
        V3UserUtil.setUid(1L);
        var guard = mock(VisualizationResourceGuard.class);
        var dashboard = new DataVisualizationInfo();
        dashboard.setOrgId(2L);
        dashboard.setStatus(1);
        dashboard.setName("日报");
        dashboard.setType("dashboard");
        dashboard.setComponentData("""
                [{"component":"DeTabs","propValue":[{"title":"在租用户统计","componentData":[{"component":"UserView","id":"11"}]}]}]
                """);
        when(guard.chart(11L,"core",AuthEnum.EXPORT_VIEW)).thenReturn(new VisualizationResourceGuard.ChartIdentity(4L,3L));
        when(guard.canvas(4L,AuthEnum.READ)).thenReturn(dashboard);
        var views = mock(ChartViewManege.class);
        var fields = mock(ChartViewQueryManage.class);
        var metric = field(12,"ratio",3);
        var day = field(13,"event_date",1);
        var n = field(14,"rent",2);
        var d = field(15,"devices",2);
        var count = field(-1,"*",2);
        count.setSummary("count");
        when(views.getDetails(11L,"core")).thenAnswer(invocation -> {
            var v = new ChartViewDTO();
            v.setId(11L);
            v.setType("table-normal");
            v.setTitle("汇总表");
            v.setTableId(3L);
            v.setSceneId(4L);
            v.setYAxis(List.of(metric));
            v.setCustomAttr(Map.of("basicStyle", Map.of("seriesSummary", List.of(Map.of(
                    "field","ratio","summary","ratio","numeratorId","14","denominatorId","15")))));
            return v;
        });
        when(fields.listByDQ(eq(3L),eq(11L),any())).thenReturn(Map.of("dimensionList",List.of(day),
                "quotaList",List.of(n,d,metric,count)));
        when(fields.createCountField(3L)).thenReturn(count);
        var data = new ChartDataManage();
        var handlers = mock(ChartHandlerManager.class);
        when(handlers.getChartHandler("antv","table-normal")).thenReturn(new TableNormalHandler());
        var dataset = new DatasetGroupInfoDTO();
        dataset.setId(3L);
        dataset.setIsCross(false);
        var datasets = mock(DatasetGroupManage.class);
        when(datasets.getQueryDatasetInfo(3L)).thenReturn(dataset);
        var access = mock(CorePermissionManage.class);
        when(access.checkAuth(any())).thenReturn(true);
        var permissions = mock(PermissionManage.class);
        when(permissions.filterColumnPermissions(any(),any(),eq(3L),eq(1L))).thenAnswer(i -> i.getArgument(0));
        var tableFields = mock(DatasetTableFieldManage.class);
        when(tableFields.selectById(13L)).thenReturn(day);
        var sql = mock(DatasetSQLManage.class);
        var ds = new DatasourceSchemaDTO();
        ds.setConfiguration("{}");
        ds.setType("starrocks");
        ds.setSchemaAlias("sample");
        when(sql.getUnionSQLForChart(eq(3L),any())).thenReturn(Map.of("sql","select * from example","dsMap",Map.of(1L,ds)));
        ReflectionTestUtils.setField(data,"datasetGroupManage",datasets);
        ReflectionTestUtils.setField(data,"datasetTableFieldManage",tableFields);
        ReflectionTestUtils.setField(data,"datasetSQLManage",sql);
        ReflectionTestUtils.setField(data,"chartViewQueryManage",fields);
        ReflectionTestUtils.setField(data,"chartHandlerManager",handlers);
        ReflectionTestUtils.setField(data,"corePermissionManage",access);
        ReflectionTestUtils.setField(data,"permissionManage",permissions);
        ReflectionTestUtils.setField(data,"chartFilterTreeService",new ChartFilterTreeService());
        var policy = mock(DataPolicyRevision.class);
        when(policy.versions(any())).thenReturn(new DataPolicyRevision.Versions(1,1,1,Map.of()));
        var query = new AlertQuery(null,null,guard,views,fields,data,policy);
        var spec = MetricAlertTest.spec(AlertSpec.Period.YESTERDAY,AlertSpec.Condition.BELOW,1,false);
        try (var providers = mockStatic(ProviderFactory.class)) {
            var provider = mock(Provider.class);
            providers.when(() -> ProviderFactory.getProvider("starrocks")).thenReturn(provider);
            when(provider.rebuildSQL(anyString(),any(),anyBoolean(),anyMap())).thenAnswer(i -> i.getArgument(0));
            when(provider.fetchResultField(any())).thenAnswer(i -> {
                String statement = ((DatasourceRequest)i.getArgument(0)).getQuery().toLowerCase(Locale.ROOT);
                assertTrue(statement.contains("2024-02-29") && statement.contains("between"), statement);
                assertTrue(statement.contains("rent") && statement.contains("devices") && !statement.contains("ratio"), statement);
                assertTrue(statement.contains("sum(") && !statement.contains("group by"), statement);
                return Map.of("data",Collections.singletonList(new String[]{"50516","5079","20"}));
            });
            var sample = query.sample(spec, MetricAlertTest.TODAY);
            assertEquals("日报 / 在租用户统计 / ratio", sample.label());
            assertTrue(sample.evaluation().matched());
            assertTrue(sample.evaluation().detail().contains("9.946"), sample.evaluation().detail());
            verify(permissions).getRowPermissionsTree(3L,1L);
            d.setDesensitized(true);
            assertThrows(DEException.class, () -> query.sample(spec, MetricAlertTest.TODAY));
            verify(provider,times(1)).fetchResultField(any());
        }
    }
}
