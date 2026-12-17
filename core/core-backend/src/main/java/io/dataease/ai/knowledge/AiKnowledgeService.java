package io.dataease.ai.knowledge;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.dataease.ai.dao.entity.CoreAiKnowledgeProfile;
import io.dataease.ai.engine.skill.AiSkillRegistry;
import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.support.AiErrors;
import io.dataease.api.ai.knowledge.AiKnowledgeDtos.*;
import jakarta.persistence.EntityManager;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.PersistenceException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
public class AiKnowledgeService {
    private final EntityManager em;
    private final AiAccess access;
    private final ObjectMapper json;

    public AiKnowledgeService(EntityManager em,AiAccess access,ObjectMapper json) {
        this.em=em;this.access=access;this.json=json;
    }
    /** Stable across login sessions; separate actor, organization, proxy and deployment mode namespaces. */
    static String ownerKey(AiAccess.Identity owner) {
        if (owner==null || owner.actor()==null || owner.deployment()==null) throw AiErrors.error("forbidden");
        return AiSkillRegistry.hash(owner.actor()+":"+owner.organization()+":"+owner.proxy()+":"+owner.deployment().mode());
    }
    private CoreAiKnowledgeProfile row(AiAccess.Identity owner) {
        access.verify(owner,false);
        return em.find(CoreAiKnowledgeProfile.class,ownerKey(owner));
    }
    private long revision(CoreAiKnowledgeProfile row) { return row==null?0:row.getRowVersion()+1; }
    public record Document(List<Entry> entries,List<Entry> versions) {}
    private Document document(CoreAiKnowledgeProfile row) {
        if (row==null) return new Document(List.of(),List.of());
        try {
            if (row.getPayload()==null||row.getPayload().length()>AiKnowledgePolicy.MAX_PAYLOAD) throw AiErrors.error("invalid");
            var document=json.readValue(row.getPayload(),Document.class);
            if (document==null||document.entries()==null||document.versions()==null
                    ||document.entries().size()>AiKnowledgePolicy.MAX_ENTRIES||document.versions().size()>24)
                throw AiErrors.error("invalid");
            return new Document(List.copyOf(document.entries()),List.copyOf(document.versions()));
        } catch (java.io.IOException malformed) { throw AiErrors.error("invalid"); }
    }
    @Transactional(readOnly=true)
    public Profile list(AiAccess.Identity owner,String datasetId) {
        var row=row(owner);
        return view(revision(row),document(row),datasetId);
    }
    @Transactional(readOnly=true)
    public AiKnowledgePolicy.Snapshot snapshot(AiAccess.Identity owner,Set<String> authorizedDatasets,
                                              String question,boolean useMemory,String selectedRecipe) {
        var row=row(owner);
        return AiKnowledgePolicy.select(revision(row),document(row).entries(),authorizedDatasets,question,useMemory,selectedRecipe);
    }
    @Transactional(readOnly=true)
    public void requireRevision(AiAccess.Identity owner,long expected) {
        access.verify(owner,false);
        var found=em.createQuery("select p.rowVersion from CoreAiKnowledgeProfile p where p.ownerKey=:owner",Long.class)
                .setParameter("owner",ownerKey(owner)).getResultList();
        long current=found.isEmpty()?0:found.getFirst()+1;
        if (current!=expected) throw AiErrors.error("scope_changed");
    }
    @Transactional
    public Profile save(AiAccess.Identity owner,Mutation mutation,String viewDataset) {
        var row=row(owner);
        expect(row,mutation.expectedRevision());
        var document=document(row);
        var values=new ArrayList<>(document.entries());
        var history=new ArrayList<>(document.versions());
        Entry previous=null;
        if (mutation.id()!=null&&!mutation.id().isBlank()) {
            String key=AiKnowledgePolicy.id(mutation.id());
            previous=values.stream().filter(entry->entry.id().equals(key)).findFirst()
                    .orElseThrow(()->AiErrors.error("forbidden"));
            values.remove(previous);
            if(previous.kind()==Kind.RECIPE)history.add(previous);
        }
        values.add(AiKnowledgePolicy.update(mutation,previous,System.currentTimeMillis()));
        if (values.size()>AiKnowledgePolicy.MAX_ENTRIES || values.stream().filter(e->e.kind()==Kind.RECIPE).count()>AiKnowledgePolicy.MAX_RECIPES)
            throw AiErrors.error("input_limit");
        return write(owner,row,values,history,viewDataset);
    }
    @Transactional
    public Profile restore(AiAccess.Identity owner,Restore request,String viewDataset) {
        var row=row(owner);
        expect(row,request.expectedRevision());
        var document=document(row);
        String id=AiKnowledgePolicy.id(request.id());
        var current=document.entries().stream().filter(entry->entry.id().equals(id)&&entry.kind()==Kind.RECIPE)
                .findFirst().orElseThrow(()->AiErrors.error("forbidden"));
        if(current.datasetId()!=null&&!Objects.equals(current.datasetId(),viewDataset))throw AiErrors.error("forbidden");
        var source=document.versions().stream().filter(entry->entry.id().equals(id)&&entry.version()==request.version())
                .findFirst().orElseThrow(()->AiErrors.error("forbidden"));
        var values=new ArrayList<>(document.entries());values.remove(current);
        var history=new ArrayList<>(document.versions());history.add(current);
        values.add(AiKnowledgePolicy.update(new Mutation(request.expectedRevision(),id,source.kind(),source.title(),
                source.content(),source.datasetId(),source.keywords(),source.stages(),source.enabled()),current,System.currentTimeMillis()));
        return write(owner,row,values,history,viewDataset);
    }
    @Transactional
    public Profile remove(AiAccess.Identity owner,Remove remove,String viewDataset) {
        var row=row(owner);
        expect(row,remove.expectedRevision());
        var document=document(row);
        var values=new ArrayList<>(document.entries());
        var history=new ArrayList<>(document.versions());
        String key=AiKnowledgePolicy.id(remove.id());
        if (!values.removeIf(entry->entry.id().equals(key))) throw AiErrors.error("forbidden");
        history.removeIf(entry->entry.id().equals(key));
        return write(owner,row,values,history,viewDataset);
    }
    @Transactional
    public Profile clear(AiAccess.Identity owner,Clear clear) {
        var row=row(owner);
        expect(row,clear.expectedRevision());
        if (row==null) return new Profile(0,List.of(),List.of());
        // Keep the versioned empty row so stale executions cannot revive deleted memory.
        return write(owner,row,List.of(),List.of(),null);
    }
    private void expect(CoreAiKnowledgeProfile row,Long expected) {
        if (expected==null || expected!=revision(row)) throw AiErrors.error("conflict");
    }
    private Profile view(long revision,Document document,String viewDataset) {
        String scope=AiKnowledgePolicy.dataset(viewDataset);
        return new Profile(revision,AiKnowledgePolicy.visible(document.entries(),scope),
                AiKnowledgePolicy.visible(document.versions(),scope));
    }
    private Profile write(AiAccess.Identity owner,CoreAiKnowledgeProfile row,List<Entry> values,List<Entry> versions,String viewDataset) {
        try {
            var history=new ArrayList<>(versions);
            while(history.size()>24)history.removeFirst();
            String payload=json.writeValueAsString(new Document(values,history));
            while(payload.length()>AiKnowledgePolicy.MAX_PAYLOAD&&!history.isEmpty()) {
                history.removeFirst();
                payload=json.writeValueAsString(new Document(values,history));
            }
            if (payload.length()>AiKnowledgePolicy.MAX_PAYLOAD) throw AiErrors.error("input_limit");
            boolean create=row==null;
            if (create) { row=new CoreAiKnowledgeProfile();row.setOwnerKey(ownerKey(owner)); }
            row.setPayload(payload);row.setUpdatedAt(System.currentTimeMillis());
            if (create) em.persist(row);
            em.flush();
            access.verify(owner,false);
            return view(revision(row),new Document(List.copyOf(values),List.copyOf(history)),viewDataset);
        } catch (OptimisticLockException concurrent) { throw AiErrors.error("conflict"); }
        catch (PersistenceException concurrent) {
            // A competing first insert or constraint failure must never overwrite another writer.
            throw AiErrors.error("conflict");
        } catch (java.io.IOException malformed) { throw AiErrors.error("invalid"); }
    }
}
