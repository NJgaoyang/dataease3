package io.dataease.ai.knowledge;

import io.dataease.api.ai.knowledge.AiKnowledgeDtos.*;
import io.dataease.ai.support.AiErrors;
import io.dataease.testutil.MessageSourceTestSupport;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class AiKnowledgePolicyTest extends MessageSourceTestSupport {
    private Entry entry(Kind kind,String title,String scope,List<String> keywords,boolean enabled) {
        return AiKnowledgePolicy.update(new Mutation(0L,null,kind,title,"业务描述",scope,keywords,
                kind==Kind.RECIPE?List.of("layout"):List.of(),enabled),null,1L);
    }
    @Test void requiresConsentAndCurrentDatasetScope() {
        var global=entry(Kind.BUSINESS_RULE,"有效订单",null,List.of("订单"),true);
        var current=entry(Kind.PREFERENCE,"布局","19",List.of(),true);
        var foreign=entry(Kind.BUSINESS_RULE,"秘密","20",List.of(),true);
        var stopped=entry(Kind.PREFERENCE,"停用",null,List.of(),false);
        var values=List.of(global,current,foreign,stopped);
        assertTrue(AiKnowledgePolicy.select(4,values,Set.of("19"),"订单分析",false,null).empty());
        var selected=AiKnowledgePolicy.select(4,values,Set.of("19"),"订单分析",true,null);
        assertEquals(4,selected.revision()); assertEquals(List.of(global,current),selected.notes());
        assertEquals(List.of(global,current,stopped),AiKnowledgePolicy.visible(values,"19"));
        assertEquals(List.of(current),AiKnowledgePolicy.select(4,values,Set.of("19"),"库存分析",true,null).notes());
    }
    @Test void choosesUniqueRecipeAndRejectsForeignExplicitRecipe() {
        var a=entry(Kind.RECIPE,"销售报表","19",List.of("销售"),true);
        var b=entry(Kind.RECIPE,"收入报表","19",List.of("销售"),true);
        var other=entry(Kind.RECIPE,"外部报表","20",List.of("销售"),true);
        assertNull(AiKnowledgePolicy.select(0,List.of(a,b),Set.of("19"),"销售分析",true,null).recipe());
        assertEquals(a,AiKnowledgePolicy.select(0,List.of(a,other),Set.of("19"),"销售分析",true,null).recipe());
        assertEquals(b,AiKnowledgePolicy.select(0,List.of(a,b),Set.of("19"),"库存",false,b.id()).recipe());
        assertThrows(AiErrors.Failure.class,()->AiKnowledgePolicy.select(0,List.of(other),Set.of("19"),"销售",true,other.id()));
        assertTrue(a.stages().containsAll(List.of("validate","preview","draft")));
    }
    @Test void enforcesBoundsAndImmutableScope() {
        var old=entry(Kind.BUSINESS_RULE,"规则","19",List.of(),true);
        assertThrows(AiErrors.Failure.class,()->AiKnowledgePolicy.update(new Mutation(0L,old.id(),old.kind(),"规则","描述","20",List.of(),List.of(),true),old,2L));
        assertThrows(AiErrors.Failure.class,()->AiKnowledgePolicy.text("data:image/jpeg;base64,abc",1000));
        assertThrows(AiErrors.Failure.class,()->AiKnowledgePolicy.text("a".repeat(1001),1000));
        assertThrows(AiErrors.Failure.class,()->AiKnowledgePolicy.dataset("9223372036854775808"));
        assertThrows(AiErrors.Failure.class,()->AiKnowledgePolicy.keywords(List.of("a")));
        assertThrows(AiErrors.Failure.class,()->AiKnowledgePolicy.update(new Mutation(0L,null,Kind.RECIPE,"规则","描述",null,List.of(),List.of("execute_sql"),true),null,1L));
    }
    @Test void capsReferenceSizeAndSelectionCount() {
        var entries=new ArrayList<Entry>();
        for(int i=0;i<40;i++)entries.add(AiKnowledgePolicy.update(new Mutation(0L,null,Kind.PREFERENCE,"布局"+i,"x".repeat(1000),null,List.of(),List.of(),true),null,i));
        var selected=AiKnowledgePolicy.select(3,entries,Set.of("19"),"布局",true,null);
        assertTrue(selected.notes().size()<=3);
        assertFalse(selected.notes().isEmpty());
        assertTrue(selected.notes().stream().mapToInt(e->e.title().length()+e.content().length()+100).sum()<=AiKnowledgePolicy.MAX_REFERENCE);
    }
}
