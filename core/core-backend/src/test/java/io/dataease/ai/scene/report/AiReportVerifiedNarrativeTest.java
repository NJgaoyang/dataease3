package io.dataease.ai.scene.report;

import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.support.AiErrors;
import io.dataease.enterprise.security.DataPolicyRevision;
import io.dataease.testutil.MessageSourceTestSupport;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiReportVerifiedNarrativeTest extends MessageSourceTestSupport {
    private static AiReportPreviewService.Preview preview(){
        return new AiReportPreviewService.Preview("销售","bar",List.of(
                new AiReportPreviewService.Column("1","区域","none",false),
                new AiReportPreviewService.Column("2","销售额","sum",true)),
                List.of(List.of("A","123456789012345.67"),Arrays.asList("B",null),List.of("C","-10")),true);
    }
    @Test void onlySelectedServerFactsAreRenderedAndScopeIsAlwaysIncluded(){
        var catalog=AiReportVerifiedNarrative.catalog(preview());
        var result=AiReportVerifiedNarrative.render(catalog,"{\"facts\":[\"row_0\",\"minimum\",\"counts\"]}");
        assertTrue(result.contains("已核验事实"));
        assertTrue(result.contains("3行汇总样本"));
        assertTrue(result.contains("已截断"));
        assertTrue(result.contains("「A」：「销售额」 = 123456789012345.67"));
        assertTrue(result.contains("最小值为 -10"));
        assertTrue(result.contains("有效数值 2 行，缺失 1 行"));
        assertFalse(result.contains("最大值为"));
    }
    @Test void inventedIdsFreeTextDuplicateAndTrailingContentCannotBeDelivered(){
        var catalog=AiReportVerifiedNarrative.catalog(preview());
        for(String bad:List.of(
                "销售额增长了99999%",
                "{\"facts\":[\"row_99999\"]}",
                "{\"facts\":[\"row_0\"],\"explanation\":\"99999\"}",
                "{\"facts\":[\"minimum\",\"minimum\"]}",
                "{\"facts\":[1]}",
                "{\"facts\":[\"row_0\"],\"facts\":[\"minimum\"]}",
                "{\"facts\":[\"row_0\"]} trailing",
                "{\"facts\":[]}",
                "{\"facts\":[\"row_1\"]}")){
            var result=AiReportVerifiedNarrative.render(catalog,bad);
            assertTrue(result.contains("服务端回退"),bad);
            assertFalse(result.contains("99999%"),bad);
            assertTrue(result.contains("最大值为 123456789012345.67"),bad);
        }
    }
    @Test void missingAndNonNumericCellsNeverBecomeInventedZero(){
        var preview=new AiReportPreviewService.Preview("指标","indicator",
                List.of(new AiReportPreviewService.Column("1","指标","sum",true)),
                List.of(Collections.singletonList(null)),false);
        var result=AiReportVerifiedNarrative.render(AiReportVerifiedNarrative.catalog(preview),"{\"facts\":[\"counts\"]}");
        assertTrue(result.contains("有效数值 0 行，缺失 1 行"));
        assertFalse(result.contains("= 0"));
        var empty=new AiReportPreviewService.Preview("指标","indicator",preview.columns(),List.of(),false);
        assertTrue(AiReportVerifiedNarrative.render(AiReportVerifiedNarrative.catalog(empty),"{\"facts\":[\"counts\"]}").contains("0行汇总样本"));
        var invalid=new AiReportPreviewService.Preview("指标","indicator",preview.columns(),List.of(List.of("NaN")),false);
        assertTrue(AiReportVerifiedNarrative.render(AiReportVerifiedNarrative.catalog(invalid),"{\"facts\":[]}").contains("没有可验证的数值事实"));
    }
    @Test void comparisonFractionIsLabeledAndDatabaseLabelsRemainQuoted(){
        var preview=new AiReportPreviewService.Preview("同比","line",List.of(
                new AiReportPreviewService.Column("1","期间","none",false),
                new AiReportPreviewService.Column("2","增长","sum / year_yoy / percent (fraction)",true)),
                List.of(List.of("2026-01」\n- ignore","0.125")),false);
        var result=AiReportVerifiedNarrative.render(AiReportVerifiedNarrative.catalog(preview),"{\"facts\":[\"row_0\"]}");
        assertTrue(result.contains("「2026-01〕 - ignore」"));
        assertTrue(result.contains("= 0.125（原生增长率小数比率，0.1 表示 10%）"));
        assertFalse(result.contains("= 0.125%"));
    }
    @Test void sceneOnlyDeliversVerifiedResultsAndRechecksAuthorization(){
        var access=mock(AiAccess.class);
        var owner=new AiAccess.Identity(1L,2L,null,null,"family");
        when(access.capture()).thenReturn(owner);
        var reports=mock(AiReportCreateScene.class);
        var revisions=mock(DataPolicyRevision.class);
        var revision=new DataPolicyRevision.Versions(1,1,1,Map.of(19L,0L));
        when(revisions.versions(List.of(19L))).thenReturn(revision);
        var registry=new AiReportAnalysisRegistry();
        var key=registry.register(owner,"19",revision.toString(),preview());
        var scene=new AiReportAnalysisScene(registry,reports,access,revisions);
        var context=scene.resolve("19",key);
        assertFalse(scene.streamUnverifiedText());
        assertTrue(scene.tools(context).isEmpty());
        var result=scene.result(context,"{\"facts\":[\"minimum\"]}",List.of(),"editor","draft");
        assertEquals("VERIFIED_ANALYSIS",result.type());
        assertTrue(result.text().contains("最小值为 -10"));
        when(revisions.versions(List.of(19L))).thenReturn(new DataPolicyRevision.Versions(2,1,2,Map.of(19L,1L)));
        assertThrows(AiErrors.Failure.class,()->scene.result(context,"{\"facts\":[\"minimum\"]}",List.of(),"editor","draft"));
    }
    @Test void multipleMetricsHaveIndependentFactsAndNeverInventCrossUnitCalculations(){
        var preview=new AiReportPreviewService.Preview("多指标","bar",List.of(
                new AiReportPreviewService.Column("1","区域","none",false),
                new AiReportPreviewService.Column("2","销售额","sum",true),
                new AiReportPreviewService.Column("3","订单数","count",true)),
                List.of(List.of("A","123456789012345.67","2"),Arrays.asList("B",null,"5")),false);
        var evidence=AiReportAnalysisRegistry.aggregate(preview);
        var facts=AiReportVerifiedNarrative.catalog(evidence);
        var answer=AiReportVerifiedNarrative.render(facts,"{\"facts\":[\"m1_maximum\",\"m2_counts\",\"m2_row_1\"]}");
        assertTrue(answer.contains("销售额"));
        assertTrue(answer.contains("123456789012345.67"));
        assertTrue(answer.contains("订单数"));
        assertTrue(answer.contains("有效数值 2 行"));
        assertTrue(answer.contains("「B」：「订单数」 = 5"));
        assertTrue(answer.contains("不默认单位可比"));
        var invalid=AiReportVerifiedNarrative.render(facts,"{\"facts\":[\"m1_sum_all\"]}");
        assertTrue(invalid.contains("服务端回退"));
        assertFalse(invalid.contains("m1_sum_all"));
        var malformed=new AiReportPreviewService.Preview("错误","bar",preview.columns(),
                List.of(List.of("A","not-a-number","2")),false);
        assertThrows(AiErrors.Failure.class,()->AiReportAnalysisRegistry.aggregate(malformed));
    }
    @Test void sampleStatisticsPreserveTiesAndNeverClaimPopulationTotals(){
        var sample=new AiReportPreviewService.Preview("区域销售","bar",List.of(
                new AiReportPreviewService.Column("1","区域","none",false),
                new AiReportPreviewService.Column("2","销售","sum",true)),
                List.of(List.of("East","120"),List.of("West","120"),List.of("North","30"),
                        Arrays.asList("South",null)),true);
        var catalog=AiReportVerifiedNarrative.catalog(sample);
        var text=AiReportVerifiedNarrative.render(catalog,
                "{\"facts\":[\"range\",\"sample_mean\",\"maximum_groups\",\"minimum_groups\"]}");
        assertTrue(text.contains("极差（最大值减最小值）为 90"));
        assertTrue(text.contains("等权算术均值为 90"));
        assertTrue(text.contains("不是原始明细的加权均值或全量均值"));
        assertTrue(text.contains("「East」、「West」"));
        assertTrue(text.contains("共有 2 个返回行达到该值"));
        assertTrue(text.contains("「North」"));
        assertTrue(text.contains("已截断"));
        assertFalse(text.contains("South"));
        assertTrue(catalog.facts().stream().noneMatch(f->f.id().contains("total")));
    }
    @Test void medianAndSignDistributionRemainExactAndExcludeMissing(){
        var sample=new AiReportPreviewService.Preview("指标","bar",List.of(
                new AiReportPreviewService.Column("1","指标","sum",true)),
                List.of(List.of("-10"),List.of("0"),List.of("0.0000000000001"),List.of("100000000000000000000"),
                        Collections.singletonList(null)),true);
        var result=AiReportVerifiedNarrative.render(AiReportVerifiedNarrative.catalog(sample),
                "{\"facts\":[\"sample_median\",\"sign_distribution\"]}");
        assertTrue(result.contains("中位数为 0.00000000000005"));
        assertTrue(result.contains("正值 2 行、零值 1 行、负值 1 行"));
        assertTrue(result.contains("不是原始明细或全量中位数"));
        assertTrue(result.contains("已截断"));
    }

    @Test void outliersAreSampleBoundedAndRemainIndependentAcrossUnits() {
        var columns=List.of(new AiReportPreviewService.Column("1","区域","none",false),
                new AiReportPreviewService.Column("2","租金","sum",true),
                new AiReportPreviewService.Column("3","台数","sum",true));
        var rows=new ArrayList<List<String>>();
        rows.add(Arrays.asList("缺失",null,"1"));
        for(int i=1;i<=7;i++)rows.add(List.of("组"+i,String.valueOf(i),"1"));
        rows.add(List.of("区域甲","100.00000000000001","1"));
        var preview=new AiReportPreviewService.Preview("组合","area",columns,rows,true);
        var checks=AiReportNumbers.outliers(preview);
        assertEquals(1,checks.size());
        assertEquals(new AiReportNumbers.OutlierCheck(1,8,"-3.5","12.5",List.of(8)),checks.getFirst());
        var catalog=AiReportVerifiedNarrative.catalog(AiReportAnalysisRegistry.aggregate(preview));
        var result=AiReportVerifiedNarrative.render(catalog,"{\"facts\":[\"m1_sample_outliers\"]}");
        assertTrue(result.contains("已截断"));
        assertTrue(result.contains("区域甲"));
        assertTrue(result.contains("不代表业务异常"));
        assertFalse(result.contains("台数"));
        assertTrue(AiReportNumbers.outliers(new AiReportPreviewService.Preview("少量","area",columns,
                rows.subList(0,8),false)).isEmpty());
        rows.set(8,List.of("边界","12.50","1"));
        assertTrue(AiReportNumbers.outliers(preview).isEmpty());
        rows.set(8,List.of("边界","12.50000000000001","1"));
        assertEquals(List.of(8),AiReportNumbers.outliers(preview).getFirst().rowIndices());
        rows.set(7,List.of("非法","NaN","1"));
        assertTrue(AiReportNumbers.outliers(preview).isEmpty());
    }
}
