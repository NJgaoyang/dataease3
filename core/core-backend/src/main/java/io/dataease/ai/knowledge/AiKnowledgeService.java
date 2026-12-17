package io.dataease.ai.knowledge;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.dataease.ai.dao.entity.CoreAiKnowledgeProfile;
import io.dataease.ai.engine.skill.AiSkillRegistry;
import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.support.AiErrors;
import io.dataease.api.ai.knowledge.AiKnowledgeDtos.*;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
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
    public record Document(List<Entry> entries,List<Entry> versions,List<String> subscriptions) {
        public Document {
            // Documents created before organization dictionaries have no subscription field.
            subscriptions=subscriptions==null?List.of():List.copyOf(subscriptions);
        }
        public Document(List<Entry> entries,List<Entry> versions) { this(entries,versions,List.of()); }
    }
    private Document document(CoreAiKnowledgeProfile row) {
        if (row==null) return new Document(List.of(),List.of());
        try {
            if (row.getPayload()==null||row.getPayload().length()>AiKnowledgePolicy.MAX_PAYLOAD) throw AiErrors.error("invalid");
            var document=json.readValue(row.getPayload(),Document.class);
            if (document==null||document.entries()==null||document.versions()==null
                    ||document.entries().size()>AiKnowledgePolicy.MAX_ENTRIES||document.versions().size()>24
                    ||document.subscriptions().size()>AiKnowledgePolicy.MAX_ENTRIES)
                throw AiErrors.error("invalid");
            return new Document(List.copyOf(document.entries()),List.copyOf(document.versions()),document.subscriptions());
        } catch (java.io.IOException malformed) { throw AiErrors.error("invalid"); }
    }
    @Transactional(readOnly=true)
    public Profile list(AiAccess.Identity owner,String datasetId) {
        var row=row(owner);
        return view(revision(row),document(row),datasetId);
    }
    @Transactional(readOnly=true)
    public Privacy privacy(AiAccess.Identity owner) {
        return new Privacy(revision(row(owner)));
    }

    static String organizationKey(AiAccess.Identity owner) {
        if (owner==null || owner.actor()==null || owner.organization()==null || owner.proxy()!=null
                || owner.deployment()==null) throw AiErrors.error("forbidden");
        return AiSkillRegistry.hash("ai-metric-dictionary:"+owner.organization()+":"+owner.deployment().mode());
    }
    private boolean dictionaryManager(AiAccess.Identity owner,String dataset) {
        access.verify(owner,false);
        var actor=EnterpriseIdentityContext.requireVerifiedActor();
        if (AiKnowledgePolicy.dataset(dataset)==null || owner.proxy()!=null
                || !Objects.equals(actor.userId(),owner.actor())
                || !Objects.equals(actor.organizationId(),owner.organization())) throw AiErrors.error("forbidden");
        return actor.organizationAdmin() || actor.systemAdmin();
    }
    private static DictionaryView dictionaryView(long revision,Document document,String dataset,boolean manager) {
        var entries=document.entries().stream().filter(e->e.kind()==Kind.METRIC && dataset.equals(e.datasetId())
                && (manager || e.enabled())).toList();
        return new DictionaryView(revision,manager,entries);
    }
    @Transactional(readOnly=true)
    public DictionaryView dictionary(AiAccess.Identity owner,String dataset) {
        boolean manager=dictionaryManager(owner,dataset);
        var row=em.find(CoreAiKnowledgeProfile.class,organizationKey(owner));
        return dictionaryView(revision(row),document(row),dataset,manager);
    }
    /** Separate write path: a personal note or Skill cannot be shared by changing a scope flag. */
    @Transactional
    public DictionaryView publish(AiAccess.Identity owner,Mutation input,String dataset) {
        if (!dictionaryManager(owner,dataset) || input.kind()!=Kind.METRIC
                || !dataset.equals(input.datasetId())) throw AiErrors.error("forbidden");
        var key=organizationKey(owner);
        var row=em.find(CoreAiKnowledgeProfile.class,key);
        expect(row,input.expectedRevision());
        var values=new ArrayList<>(document(row).entries());
        Entry previous=null;
        if (input.id()!=null) {
            previous=metric(values,dataset,input.id());
            values.remove(previous);
        }
        var updated=AiKnowledgePolicy.update(input,previous,System.currentTimeMillis());
        AiKnowledgePolicy.requireUnique(updated,values);
        values.add(updated);
        if (values.size()>AiKnowledgePolicy.MAX_ENTRIES) throw AiErrors.error("input_limit");
        return writeDictionary(owner,row,key,values,dataset);
    }
    @Transactional
    public DictionaryView unpublish(AiAccess.Identity owner,Remove input,String dataset) {
        if (!dictionaryManager(owner,dataset)) throw AiErrors.error("forbidden");
        var key=organizationKey(owner);
        var row=em.find(CoreAiKnowledgeProfile.class,key);
        expect(row,input.expectedRevision());
        var values=new ArrayList<>(document(row).entries());
        values.remove(metric(values,dataset,input.id()));
        return writeDictionary(owner,row,key,values,dataset);
    }
    private static Entry metric(List<Entry> values,String dataset,String id) {
        String key=AiKnowledgePolicy.id(id);
        return values.stream().filter(e->e.kind()==Kind.METRIC && dataset.equals(e.datasetId()) && e.id().equals(key))
                .findFirst().orElseThrow(()->AiErrors.error("forbidden"));
    }
    private DictionaryView writeDictionary(AiAccess.Identity owner,CoreAiKnowledgeProfile row,String key,
                                           List<Entry> values,String dataset) {
        var profile=write(owner,row,key,values,List.of(),dataset,List.of());
        if (!dictionaryManager(owner,dataset)) throw AiErrors.error("forbidden");
        return new DictionaryView(profile.revision(),true,profile.entries());
    }
    @Transactional
    public Profile subscribe(AiAccess.Identity owner,Subscription request,String dataset) {
        dictionaryManager(owner,dataset);
        var row=row(owner);
        expect(row,request.expectedRevision());
        var document=document(row);
        var selected=new LinkedHashSet<>(document.subscriptions());
        if (Boolean.TRUE.equals(request.subscribed())) selected.add(dataset);
        else selected.remove(dataset);
        if (selected.size()>AiKnowledgePolicy.MAX_ENTRIES) throw AiErrors.error("input_limit");
        return write(owner,row,ownerKey(owner),document.entries(),document.versions(),dataset,List.copyOf(selected));
    }
    @Transactional(readOnly=true)
    public AiKnowledgePolicy.Snapshot snapshot(AiAccess.Identity owner,Set<String> authorizedDatasets,
                                              String question,boolean useMemory,String selectedRecipe) {
        var row=row(owner);
        var personal=document(row);
        var datasets=new HashSet<>(personal.subscriptions());
        datasets.retainAll(authorizedDatasets);
        if (datasets.isEmpty()) {
            return AiKnowledgePolicy.select(revision(row),personal.entries(),authorizedDatasets,question,useMemory,selectedRecipe);
        }
        var shared=em.find(CoreAiKnowledgeProfile.class,organizationKey(owner));
        var candidates=new ArrayList<>(personal.entries());
        if (useMemory) {
            document(shared).entries().stream()
                    .filter(e->e.kind()==Kind.METRIC && e.enabled() && datasets.contains(e.datasetId()))
                    .forEach(candidates::add);
        }
        return AiKnowledgePolicy.select(combinedRevision(revision(row),revision(shared)),candidates,
                authorizedDatasets,question,useMemory,selectedRecipe);
    }
    // The negative internal token encodes both optimistic versions without altering public revisions.
    static long combinedRevision(long personal,long shared) {
        if (personal<0 || personal>Integer.MAX_VALUE || shared<0 || shared>0xffffffffL)
            throw AiErrors.error("scope_changed");
        return Long.MIN_VALUE | (personal << 32) | shared;
    }
    @Transactional(readOnly=true)
    public void requireRevision(AiAccess.Identity owner,long expected) {
        access.verify(owner,false);
        if (expected<0) {
            String personal=ownerKey(owner), shared=organizationKey(owner);
            var found=em.createQuery("select p.ownerKey, p.rowVersion from CoreAiKnowledgeProfile p "
                    +"where p.ownerKey in :keys",Object[].class)
                    .setParameter("keys",List.of(personal,shared)).getResultList();
            long personalVersion=0, sharedVersion=0;
            for (var item:found) {
                if (personal.equals(item[0])) personalVersion=(Long)item[1]+1;
                if (shared.equals(item[0])) sharedVersion=(Long)item[1]+1;
            }
            if (combinedRevision(personalVersion,sharedVersion)!=expected) throw AiErrors.error("scope_changed");
            return;
        }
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
            if(previous.kind()==Kind.RECIPE || previous.kind()==Kind.METRIC)history.add(previous);
        }
        var updated=AiKnowledgePolicy.update(mutation,previous,System.currentTimeMillis());
        if (updated.datasetId()!=null && !updated.datasetId().equals(viewDataset)) throw AiErrors.error("forbidden");
        AiKnowledgePolicy.requireUnique(updated,values);
        values.add(updated);
        if (values.size()>AiKnowledgePolicy.MAX_ENTRIES || values.stream().filter(e->e.kind()==Kind.RECIPE).count()>AiKnowledgePolicy.MAX_RECIPES)
            throw AiErrors.error("input_limit");
        return write(owner,row,ownerKey(owner),values,history,viewDataset,document.subscriptions());
    }
    @Transactional
    public Profile restore(AiAccess.Identity owner,Restore request,String viewDataset) {
        var row=row(owner);
        expect(row,request.expectedRevision());
        var document=document(row);
        String id=AiKnowledgePolicy.id(request.id());
        var current=document.entries().stream().filter(entry->entry.id().equals(id)
                        && (entry.kind()==Kind.RECIPE || entry.kind()==Kind.METRIC))
                .findFirst().orElseThrow(()->AiErrors.error("forbidden"));
        if(current.datasetId()!=null&&!Objects.equals(current.datasetId(),viewDataset))throw AiErrors.error("forbidden");
        var source=document.versions().stream().filter(entry->entry.id().equals(id)&&entry.version()==request.version())
                .findFirst().orElseThrow(()->AiErrors.error("forbidden"));
        var values=new ArrayList<>(document.entries());values.remove(current);
        var history=new ArrayList<>(document.versions());history.add(current);
        var updated=AiKnowledgePolicy.update(new Mutation(request.expectedRevision(),id,source.kind(),source.title(),
                source.content(),source.datasetId(),source.keywords(),source.stages(),source.enabled(),source.metric()),
                current,System.currentTimeMillis());
        AiKnowledgePolicy.requireUnique(updated,values);
        values.add(updated);
        return write(owner,row,ownerKey(owner),values,history,viewDataset,document.subscriptions());
    }
    @Transactional
    public Profile remove(AiAccess.Identity owner,Remove remove,String viewDataset) {
        var row=row(owner);
        expect(row,remove.expectedRevision());
        var document=document(row);
        var values=new ArrayList<>(document.entries());
        var history=new ArrayList<>(document.versions());
        String key=AiKnowledgePolicy.id(remove.id());
        if (!values.removeIf(entry->entry.id().equals(key) && (entry.datasetId()==null
                || entry.datasetId().equals(viewDataset)))) throw AiErrors.error("forbidden");
        history.removeIf(entry->entry.id().equals(key));
        return write(owner,row,ownerKey(owner),values,history,viewDataset,document.subscriptions());
    }
    @Transactional
    public Profile clear(AiAccess.Identity owner,Clear clear) {
        var row=row(owner);
        expect(row,clear.expectedRevision());
        if (row==null) return new Profile(0,List.of(),List.of());
        // Keep the versioned empty row so stale executions cannot revive deleted memory.
        return write(owner,row,ownerKey(owner),List.of(),List.of(),null,List.of());
    }
    private void expect(CoreAiKnowledgeProfile row,Long expected) {
        if (expected==null || expected!=revision(row)) throw AiErrors.error("conflict");
    }
    private Profile view(long revision,Document document,String viewDataset) {
        String scope=AiKnowledgePolicy.dataset(viewDataset);
        return new Profile(revision,AiKnowledgePolicy.visible(document.entries(),scope),
                AiKnowledgePolicy.visible(document.versions(),scope),scope!=null && document.subscriptions().contains(scope));
    }
    private Profile write(AiAccess.Identity owner,CoreAiKnowledgeProfile row,String key,List<Entry> values,
                          List<Entry> versions,String viewDataset,List<String> subscriptions) {
        try {
            var history=new ArrayList<>(versions);
            while(history.size()>24)history.removeFirst();
            String payload=json.writeValueAsString(new Document(values,history,subscriptions));
            while(payload.length()>AiKnowledgePolicy.MAX_PAYLOAD&&!history.isEmpty()) {
                history.removeFirst();
                payload=json.writeValueAsString(new Document(values,history,subscriptions));
            }
            if (payload.length()>AiKnowledgePolicy.MAX_PAYLOAD) throw AiErrors.error("input_limit");
            boolean create=row==null;
            if (create) { row=new CoreAiKnowledgeProfile();row.setOwnerKey(key); }
            row.setPayload(payload);row.setUpdatedAt(System.currentTimeMillis());
            if (create) em.persist(row);
            em.flush();
            access.verify(owner,false);
            return view(revision(row),new Document(List.copyOf(values),List.copyOf(history),subscriptions),viewDataset);
        } catch (OptimisticLockException concurrent) { throw AiErrors.error("conflict"); }
        catch (PersistenceException concurrent) {
            // A competing first insert or constraint failure must never overwrite another writer.
            throw AiErrors.error("conflict");
        } catch (java.io.IOException malformed) { throw AiErrors.error("invalid"); }
    }
}
