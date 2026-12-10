package io.dataease.ai.scene.report;

import io.dataease.ai.support.AiErrors;
import io.dataease.api.visualization.request.DataVisualizationBaseRequest;
import io.dataease.chart.manage.ChartDataManage;
import io.dataease.constant.AuthEnum;
import io.dataease.dao.auto.entity.DataVisualizationInfo;
import io.dataease.visualization.dao.auto.mapper.DataVisualizationInfoRepository;
import io.dataease.dataset.utils.DatasetUtils;
import io.dataease.enterprise.security.VisualizationResourceGuard;
import io.dataease.enterprise.service.ResourceAuthorizationService;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.extensions.view.dto.ChartViewFieldDTO;
import io.dataease.testutil.MessageSourceTestSupport;
import io.dataease.visualization.manage.CoreVisualizationManage;
import io.dataease.visualization.manage.VisualizationDraftManage;
import io.dataease.visualization.server.DataVisualizationServer;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiReportNativeSaveTransactionTest extends MessageSourceTestSupport {
    @Test void nativeDraftTransactionRollsBackChartAndFormulaWritesTogether(){
        var source=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1","sa","");
        var jdbc=new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE write_log(kind VARCHAR(20) NOT NULL)");
        var target=new DataVisualizationServer();
        var guard=mock(VisualizationResourceGuard.class);
        var resources=mock(DataVisualizationInfoRepository.class);
        var draftLock=mock(VisualizationDraftManage.class);
        var drafts=mock(CoreVisualizationManage.class);
        var chartData=mock(ChartDataManage.class);
        var formula=mock(AiReportFormulaCommitService.class);
        var auth=mock(ResourceAuthorizationService.class);
        var canvas=new DataVisualizationInfo();canvas.setId(700L);canvas.setType("dashboard");
        canvas.setPid(-1L);canvas.setStatus(1);canvas.setContentId("previous");
        when(guard.canvas(700L,AuthEnum.MANAGE)).thenReturn(canvas);
        when(resources.findDvInfoStats(700L)).thenReturn(1);
        when(draftLock.lockAndCheck(any())).thenReturn(canvas);
        ReflectionTestUtils.setField(target,"resourceAuthorization",auth);
        ReflectionTestUtils.setField(target,"resourceGuard",guard);
        ReflectionTestUtils.setField(target,"visualizationDraftManage",draftLock);
        ReflectionTestUtils.setField(target,"dataVisualizationInfoRepository",resources);
        ReflectionTestUtils.setField(target,"coreVisualizationManage",drafts);
        ReflectionTestUtils.setField(target,"chartDataManage",chartData);
        ReflectionTestUtils.setField(target,"aiReportFormulaCommit",formula);
        var proxy=new AspectJProxyFactory(target);proxy.setProxyTargetClass(true);
        var tx=new TransactionInterceptor();tx.setTransactionManager(new DataSourceTransactionManager(source));
        tx.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());proxy.addAdvice(tx);
        DataVisualizationServer server=proxy.getProxy();
        var generated=new ChartViewFieldDTO();generated.setId(1002L);
        when(formula.prepare(any(),eq(Set.of(1001L)))).thenAnswer(call->{
            var r=(DataVisualizationBaseRequest)call.getArgument(0);
            var metric=r.getCanvasViewInfo().get(1001L).getYAxis().getFirst();
            assertEquals("SUM([101])",metric.getOriginName());metric.setAiFormulaTicket(null);
            return List.of(generated);
        });
        doAnswer(call->{jdbc.update("INSERT INTO write_log VALUES ('draft')");return null;}).when(drafts).innerEditDraft(any());
        doAnswer(call->{jdbc.update("INSERT INTO write_log VALUES ('chart')");return null;}).when(chartData).saveChartViewFromVisualization(anySet(),eq(700L),anyMap());
        doAnswer(call->{
            jdbc.update("INSERT INTO write_log VALUES ('field')");
            throw AiErrors.error("invalid");
        }).when(formula).persist(anyList());
        assertThrows(AiErrors.Failure.class,()->server.updateCanvas(request(true)));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM write_log",Integer.class));
        var order=inOrder(draftLock,formula,drafts,chartData);
        order.verify(draftLock).lockAndCheck(any());
        order.verify(formula).prepare(any(),eq(Set.of(1001L)));
        order.verify(drafts).innerEditDraft(any());
        order.verify(chartData).saveChartViewFromVisualization(anySet(),eq(700L),anyMap());
        order.verify(formula).persist(anyList());
        clearInvocations(formula,drafts,chartData);
        assertThrows(RuntimeException.class,()->server.updateCanvas(request(false)));
        verifyNoInteractions(formula,drafts,chartData);
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM write_log",Integer.class));
        doAnswer(call->{jdbc.update("INSERT INTO write_log VALUES ('field')");return null;}).when(formula).persist(anyList());
        server.updateCanvas(request(true));
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM write_log",Integer.class));
    }
    private static DataVisualizationBaseRequest request(boolean checkHistory){
        var field=new ChartViewFieldDTO();field.setId(1002L);field.setExtField(2);
        field.setOriginName(DatasetUtils.getEncode("SUM([101])"));field.setAiFormulaTicket("ticket");
        var chart=new ChartViewDTO();chart.setId(1001L);chart.setTableId(19L);chart.setYAxis(List.of(field));
        var r=new DataVisualizationBaseRequest();r.setId(700L);r.setPid(-1L);r.setType("dashboard");
        r.setName("AI chart");r.setContentId("next");r.setExpectedContentId("previous");r.setCheckHistory(checkHistory);
        r.setComponentData("[{\"id\":\"1001\",\"component\":\"UserView\"}]");
        r.setCanvasViewInfo(Map.of(1001L,chart));return r;
    }
}
