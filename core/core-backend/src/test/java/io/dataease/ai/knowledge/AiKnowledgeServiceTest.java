package io.dataease.ai.knowledge;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.dataease.ai.dao.entity.CoreAiKnowledgeProfile;
import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.support.AiErrors;
import io.dataease.api.ai.knowledge.AiKnowledgeDtos.*;
import io.dataease.testutil.MessageSourceTestSupport;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Repository contract fixture; production Hibernate migration and concurrency require a real database test. */
class AiKnowledgeServiceTest extends MessageSourceTestSupport {
    private AiAccess.Identity identity(long actor,long org,String family) {
        var identity=mock(AiAccess.Identity.class,RETURNS_DEEP_STUBS);
        when(identity.actor()).thenReturn(actor);
        when(identity.organization()).thenReturn(org);
        when(identity.sessionFamily()).thenReturn(family);
        return identity;
    }
    @SuppressWarnings("unchecked")
    @Test void remembersAcrossSessionsIsolatesOwnersAndKeepsDeletionFence() {
        var rows=new HashMap<String,CoreAiKnowledgeProfile>();
        var original=new HashMap<String,String>();
        var em=mock(EntityManager.class);
        when(em.find(eq(CoreAiKnowledgeProfile.class),anyString())).thenAnswer(call->rows.get(call.getArgument(1)));
        doAnswer(call->{
            CoreAiKnowledgeProfile row=call.getArgument(0);
            row.setRowVersion(0L);rows.put(row.getOwnerKey(),row);original.put(row.getOwnerKey(),row.getPayload());return null;
        }).when(em).persist(any(CoreAiKnowledgeProfile.class));
        doAnswer(call->{
            rows.forEach((key,row)->{if(!Objects.equals(original.put(key,row.getPayload()),row.getPayload()))row.setRowVersion(row.getRowVersion()+1);});return null;
        }).when(em).flush();
        var query=(TypedQuery<Long>)mock(TypedQuery.class);
        when(em.createQuery(anyString(),eq(Long.class))).thenReturn(query);
        when(query.setParameter(eq("owner"),anyString())).thenAnswer(call->{
            CoreAiKnowledgeProfile row=rows.get(call.getArgument(1));
            when(query.getResultList()).thenReturn(row==null?List.of():List.of(row.getRowVersion()));return query;
        });
        var service=new AiKnowledgeService(em,mock(AiAccess.class),new ObjectMapper());
        var owner=identity(1L,10L,"session1");var renewed=identity(1L,10L,"session2");
        var other=identity(2L,10L,"session3");var otherOrg=identity(1L,20L,"session4");
        var first=service.save(owner,new Mutation(0L,null,Kind.RECIPE,"销售","按月展示", "19",List.of("销售"),List.of("layout"),true),"19");
        var entry=first.entries().getFirst();
        assertEquals(1,first.revision());assertEquals(first,service.list(renewed,"19"));
        assertTrue(service.list(other,"19").entries().isEmpty());assertTrue(service.list(otherOrg,"19").entries().isEmpty());
        assertTrue(service.list(renewed,"20").entries().isEmpty());
        assertThrows(AiErrors.Failure.class,()->service.save(owner,new Mutation(0L,null,Kind.PREFERENCE,"冲突","描述",null,List.of(),List.of(),true),null));
        var next=service.save(renewed,new Mutation(1L,entry.id(),entry.kind(),entry.title(),"按周展示",entry.datasetId(),entry.keywords(),entry.stages(),true),"19");
        assertEquals(2,next.revision());assertEquals(entry,next.versions().getFirst());
        assertThrows(AiErrors.Failure.class,()->service.requireRevision(owner,1));
        var restored=service.restore(owner,new Restore(2L,entry.id(),1L),"19");
        assertEquals(3,restored.entries().getFirst().version());assertEquals(entry.content(),restored.entries().getFirst().content());
        var cleared=service.clear(owner,new Clear(3L));
        assertEquals(4,cleared.revision());assertTrue(cleared.entries().isEmpty());assertTrue(cleared.versions().isEmpty());
        assertThrows(AiErrors.Failure.class,()->service.requireRevision(renewed,3));
        service.requireRevision(renewed,4);
    }
}
