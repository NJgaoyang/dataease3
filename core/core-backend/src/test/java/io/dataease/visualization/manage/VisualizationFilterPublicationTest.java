package io.dataease.visualization.manage;

import com.querydsl.core.types.EntityPath;
import com.querydsl.core.types.Predicate;
import com.querydsl.jpa.impl.JPADeleteClause;
import com.querydsl.jpa.impl.JPAQuery;
import com.querydsl.jpa.impl.JPAQueryFactory;
import io.dataease.chart.manage.ChartViewManege;
import io.dataease.dao.auto.entity.CoreChartView;
import io.dataease.dao.auto.entity.DataVisualizationInfo;
import io.dataease.dao.auto.entity.QCoreChartView;
import io.dataease.visualization.dao.auto.entity.QSnapshotCoreChartView;
import io.dataease.visualization.dao.auto.entity.SnapshotCoreChartView;
import io.dataease.visualization.dao.auto.entity.SnapshotDataVisualizationInfo;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class VisualizationFilterPublicationTest {
    @Test
    @SuppressWarnings({"unchecked","rawtypes"})
    void filterViewIsTransferredInBothDirectionsButIsNotAnActiveDataChart() {
        var store = new VisualizationResourceStore();
        var em = mock(EntityManager.class);
        var factory = mock(JPAQueryFactory.class);
        ReflectionTestUtils.setField(store,"entityManager",em);
        ReflectionTestUtils.setField(store,"queryFactory",factory);
        ReflectionTestUtils.setField(store,"chartViewManege",mock(ChartViewManege.class));
        // Repository interfaces are resolved directly from fields to avoid relying on
        // the table store's internal package layout.
        for(String field:List.of("dataVisualizationInfoRepository","snapshotDataVisualizationInfoRepository")){
            try {
                ReflectionTestUtils.setField(store,field,mock(VisualizationResourceStore.class.getDeclaredField(field).getType()));
            }catch(ReflectiveOperationException e){throw new AssertionError(e);}
        }
        var published=new DataVisualizationInfo();
        published.setId(41L);
        published.setComponentData("""
            [{"id":"51","component":"VQuery","propValue":[{"name":"月份","optionOrder":"desc"}]},
             {"id":"52","component":"UserView","innerType":"table-normal"}]
            """);
        var draft=new SnapshotDataVisualizationInfo();
        draft.setId(41L);
        draft.setComponentData(published.getComponentData());
        when(em.find(DataVisualizationInfo.class,41L)).thenReturn(published);
        when(em.find(SnapshotDataVisualizationInfo.class,41L)).thenReturn(draft);
        var draftFilter=new SnapshotCoreChartView();
        draftFilter.setId(51L);draftFilter.setSceneId(41L);draftFilter.setType("VQuery");
        draftFilter.setCustomStyle("{\"component\":{\"btnList\":[\"clear\",\"reset\"],\"title\":\"筛选条件\"}}");
        var draftChart=new SnapshotCoreChartView();
        draftChart.setId(52L);draftChart.setSceneId(41L);draftChart.setType("table-normal");
        var coreFilter=new CoreChartView();
        coreFilter.setId(51L);coreFilter.setSceneId(41L);coreFilter.setType("VQuery");
        coreFilter.setCustomStyle(draftFilter.getCustomStyle());
        var coreChart=new CoreChartView();
        coreChart.setId(52L);coreChart.setSceneId(41L);coreChart.setType("table-normal");
        var persisted=new ArrayList<Object>();
        doAnswer(inv->{persisted.add(inv.getArgument(0));return null;}).when(em).persist(any());
        var filters=new ArrayList<String>();
        when(factory.selectFrom(any(EntityPath.class))).thenAnswer(inv->{
            EntityPath entity=inv.getArgument(0);
            JPAQuery query=mock(JPAQuery.class);
            when(query.where(any(Predicate[].class))).thenAnswer(w->{
                Predicate[] predicates=(Predicate[])w.getRawArguments()[0];
                if(entity.equals(QSnapshotCoreChartView.snapshotCoreChartView)||entity.equals(QCoreChartView.coreChartView)){
                    String filter=String.valueOf(predicates[1]);
                    filters.add(filter);
                    boolean includesFilter=filter.contains("51");
                    when(query.fetch()).thenReturn(entity.equals(QSnapshotCoreChartView.snapshotCoreChartView)
                        ? (includesFilter?List.of(draftFilter,draftChart):List.of(draftChart))
                        : (includesFilter?List.of(coreFilter,coreChart):List.of(coreChart)));
                }else when(query.fetch()).thenReturn(List.of());
                return query;
            });
            return query;
        });
        when(factory.delete(any(EntityPath.class))).thenAnswer(inv->{
            var delete=mock(JPADeleteClause.class);
            when(delete.where(any(Predicate.class))).thenReturn(delete);
            return delete;
        });
        assertEquals(java.util.Set.of(52L),store.publishDraft(41L));
        var copied= persisted.stream().filter(CoreChartView.class::isInstance).map(CoreChartView.class::cast).filter(c->c.getId().equals(51L)).findFirst().orElseThrow();
        assertEquals(draftFilter.getCustomStyle(),copied.getCustomStyle());
        assertEquals(41L,copied.getSceneId());
        persisted.clear();
        store.restoreDraft(41L);
        var recovered=persisted.stream().filter(SnapshotCoreChartView.class::isInstance).map(SnapshotCoreChartView.class::cast).filter(c->c.getId().equals(51L)).findFirst().orElseThrow();
        assertEquals(coreFilter.getCustomStyle(),recovered.getCustomStyle());
        assertEquals(2,filters.size());
        assertTrue(filters.stream().allMatch(f->f.contains("51")&&f.contains("52")));
    }
}
