package io.dataease.ai.knowledge;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.dataease.ai.dao.entity.CoreAiKnowledgeProfile;
import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.support.AiErrors;
import io.dataease.api.ai.knowledge.AiKnowledgeDtos.*;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.ai.security.identity.AiDeploymentMode;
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
        when(identity.proxy()).thenReturn(null);
        when(identity.deployment()).thenReturn(new AiDeploymentMode.State(AiDeploymentMode.Mode.COMMUNITY_RBAC,"test"));
        when(identity.sessionFamily()).thenReturn(family);
        return identity;
    }
    @SuppressWarnings("unchecked")
    private AiKnowledgeService service() {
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
        var paired=(TypedQuery<Object[]>)mock(TypedQuery.class);
        when(em.createQuery(anyString(),eq(Object[].class))).thenReturn(paired);
        when(paired.setParameter(eq("keys"),anyList())).thenAnswer(call->{
            List<String> keys=call.getArgument(1);
            var result=keys.stream().map(rows::get).filter(Objects::nonNull)
                    .map(row->new Object[]{row.getOwnerKey(),row.getRowVersion()}).toList();
            when(paired.getResultList()).thenReturn(result);
            return paired;
        });
        return new AiKnowledgeService(em,mock(AiAccess.class),new ObjectMapper());
    }
    @Test void remembersAcrossSessionsIsolatesOwnersAndKeepsDeletionFence() {
        var service=service();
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

    private Mutation rate(long revision,String id,String definition) {
        return new Mutation(revision,id,Kind.METRIC,"出租率",definition,"19",List.of("在租占比"),List.of(),true,
                new Metric("每日按设备去重","%"));
    }
    @Test void privateCorrectionCanBeRestoredAndCannotBeDeletedFromAnotherDataset() {
        var service=service();
        var owner=identity(1L,10L,"session1");
        var first=service.save(owner,rate(0,null,"旧口径"),"19").entries().getFirst();
        var next=service.save(owner,rate(1,first.id(),"新口径"),"19");
        assertEquals(first,next.versions().getFirst());
        assertEquals("新口径",next.entries().getFirst().content());
        assertThrows(AiErrors.Failure.class,()->service.remove(owner,new Remove(2L,first.id()),"20"));
        var restored=service.restore(owner,new Restore(2L,first.id(),1L),"19");
        assertEquals(first.metric(),restored.entries().getFirst().metric());
        assertEquals("旧口径",restored.entries().getFirst().content());
        assertEquals(new Privacy(3),service.privacy(owner));
    }

    @Test void organizationPublicationRequiresManagerAndExplicitPerDatasetSubscription() {
        var service=service();
        var manager=identity(1L,10L,"admin");
        var member=identity(2L,10L,"user");
        var outsider=identity(2L,20L,"other");
        try (var context=mockStatic(EnterpriseIdentityContext.class)) {
            var admin=new EnterpriseIdentityContext.Identity(1L,10L,false,true,"admin",true);
            var user=new EnterpriseIdentityContext.Identity(2L,10L,false,false,"user",true);
            context.when(EnterpriseIdentityContext::requireVerifiedActor).thenReturn(admin);
            var first=service.publish(manager,rate(0,null,"正式口径"),"19");
            assertTrue(first.canManage());
            assertTrue(service.list(manager,"19").entries().isEmpty());
            var id=first.entries().getFirst().id();
            assertThrows(AiErrors.Failure.class,()->service.unpublish(manager,new Remove(1L,id),"20"));
            context.when(EnterpriseIdentityContext::requireVerifiedActor).thenReturn(user);
            assertThrows(AiErrors.Failure.class,()->service.publish(member,rate(1,id,"不允许"),"19"));
            assertThrows(AiErrors.Failure.class,()->service.dictionary(outsider,"19"));
            assertFalse(service.dictionary(member,"19").canManage());
            assertTrue(service.dictionary(member,"20").entries().isEmpty());
            assertTrue(service.snapshot(member,Set.of("19"),"出租率",true,null).empty());
            assertTrue(service.subscribe(member,new Subscription(0L,true),"19").subscribed());
            assertTrue(service.snapshot(member,Set.of("20"),"出租率",true,null).empty());
            assertTrue(service.snapshot(member,Set.of("19"),"出租率",false,null).empty());
            var snapshot=service.snapshot(member,Set.of("19"),"出租率",true,null);
            assertEquals(id,snapshot.notes().getFirst().id());
            service.requireRevision(member,snapshot.revision());
            context.when(EnterpriseIdentityContext::requireVerifiedActor).thenReturn(admin);
            service.publish(manager,rate(1,id,"修订版"),"19");
            assertThrows(AiErrors.Failure.class,()->service.requireRevision(member,snapshot.revision()));
            context.when(EnterpriseIdentityContext::requireVerifiedActor).thenReturn(user);
            var changed=service.snapshot(member,Set.of("19"),"出租率",true,null);
            service.clear(member,new Clear(1L));
            assertThrows(AiErrors.Failure.class,()->service.requireRevision(member,changed.revision()));
            assertTrue(service.snapshot(member,Set.of("19"),"出租率",true,null).empty());
            assertEquals("修订版",service.dictionary(member,"19").entries().getFirst().content());
            context.when(EnterpriseIdentityContext::requireVerifiedActor)
                    .thenReturn(new EnterpriseIdentityContext.Identity(2L,20L,false,false,"other",true));
            assertTrue(service.dictionary(outsider,"19").entries().isEmpty());
        }
    }
}
