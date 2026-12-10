package io.dataease.ai.scene.report;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AiReportDatasetRankerTest {
    @Test void ranksAuthorizedNameAndFieldsWithoutDuplicateWeight() {
        var candidates=List.of(
                new AiReportDatasetRanker.Candidate("1","库存明细",List.of("数量")),
                new AiReportDatasetRanker.Candidate("2","销售分析",List.of("销售额","区域","销售额")),
                new AiReportDatasetRanker.Candidate("3","客户",List.of("姓名")));
        var result=AiReportDatasetRanker.rank("制作销售分析，显示销售额和区域",candidates);
        assertEquals(1,result.size());assertEquals("2",result.getFirst().id());
        assertEquals(List.of("销售分析","销售额","区域"),result.getFirst().matched());
        assertEquals("2",AiReportDatasetRanker.shortlist("销售分析",candidates).getFirst());
        assertTrue(AiReportDatasetRanker.rank("没有匹配",candidates).isEmpty());
    }
}
