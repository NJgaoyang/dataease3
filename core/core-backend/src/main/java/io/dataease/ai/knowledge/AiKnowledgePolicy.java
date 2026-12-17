package io.dataease.ai.knowledge;

import io.dataease.ai.engine.skill.AiSkillRegistry;
import io.dataease.ai.support.AiErrors;
import io.dataease.api.ai.knowledge.AiKnowledgeDtos.*;

import java.text.Normalizer;
import java.util.*;

/** Pure validation and deterministic, bounded relevance selection. Never executes knowledge text. */
public final class AiKnowledgePolicy {
    private AiKnowledgePolicy() {}
    public static final int MAX_ENTRIES=40, MAX_RECIPES=12, MAX_PAYLOAD=60_000, MAX_NOTES=6, MAX_REFERENCE=3600;
    public record Snapshot(long revision, List<Entry> notes, Entry recipe) {
        public Snapshot { notes=List.copyOf(notes); }
        public boolean empty() { return notes.isEmpty() && recipe==null; }
    }

    static String dataset(String value) {
        if (value==null || value.isBlank()) return null;
        if (!value.matches("[1-9][0-9]{0,18}")) throw AiErrors.error("invalid");
        try { Long.parseLong(value); } catch (NumberFormatException invalid) { throw AiErrors.error("invalid"); }
        return value;
    }
    static String id(String value) {
        try {
            if (value==null || !UUID.fromString(value).toString().equals(value)) throw new IllegalArgumentException();
            return value;
        } catch (IllegalArgumentException invalid) { throw AiErrors.error("invalid"); }
    }
    static String text(String value,int limit) {
        if (value==null || value.isBlank() || value.length()>limit || value.codePoints().anyMatch(c ->
                Character.isISOControl(c) && c!='\n' && c!='\t')) throw AiErrors.error("invalid");
        // Never accept uploaded image data as memory. Business text remains untrusted.
        if (value.toLowerCase(Locale.ROOT).contains("data:image/")) throw AiErrors.error("invalid");
        return value.strip();
    }
    static List<String> keywords(List<String> values) {
        if (values==null) return List.of();
        if (values.size()>8) throw AiErrors.error("invalid");
        var normalized=new LinkedHashSet<String>();
        for (String value:values) {
            String word=text(value,32);
            if (normalize(word).length()<2 || !normalized.add(word)) throw AiErrors.error("invalid");
        }
        return List.copyOf(normalized);
    }
    static Entry update(Mutation mutation,Entry old,long now) {
        if (mutation==null || mutation.kind()==null || mutation.enabled()==null) throw AiErrors.error("invalid");
        if (old!=null && (!Objects.equals(old.kind(),mutation.kind()) ||
                !Objects.equals(old.datasetId(),dataset(mutation.datasetId())))) throw AiErrors.error("invalid");
        var stages=mutation.kind()==Kind.RECIPE ? AiSkillRegistry.recipeStages(mutation.stages()) : List.<String>of();
        if (mutation.kind()!=Kind.RECIPE && mutation.stages()!=null && !mutation.stages().isEmpty()) throw AiErrors.error("invalid");
        return new Entry(old==null?UUID.randomUUID().toString():old.id(),mutation.kind(),
                text(mutation.title(),80),text(mutation.content(),1000),dataset(mutation.datasetId()),
                keywords(mutation.keywords()),stages,mutation.enabled(),old==null?1:old.version()+1,
                old==null?now:old.createdAt(),now);
    }
    static List<Entry> visible(List<Entry> entries,String datasetId) {
        return entries.stream().filter(entry -> entry.datasetId()==null||Objects.equals(entry.datasetId(),datasetId)).toList();
    }
    static String normalize(String value) {
        return Normalizer.normalize(Objects.toString(value,""),Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]","");
    }
    private static int score(Entry entry,String question) {
        int score=0;
        for (String keyword:entry.keywords()) if (question.contains(normalize(keyword))) score+=10;
        String title=normalize(entry.title());
        if (title.length()>=2 && question.contains(title)) score+=5;
        return score;
    }
    public static Snapshot select(long revision,List<Entry> entries,Set<String> authorizedDatasets,
                                  String question,boolean useMemory,String selectedRecipe) {
        String normalized=normalize(question);
        var candidates=entries.stream().filter(Entry::enabled)
                .filter(entry->entry.datasetId()==null||authorizedDatasets.contains(entry.datasetId())).toList();
        Entry recipe=null;
        if (selectedRecipe!=null&&!selectedRecipe.isBlank()) {
            String key=id(selectedRecipe);
            recipe=candidates.stream().filter(entry->entry.kind()==Kind.RECIPE&&entry.id().equals(key))
                    .findFirst().orElseThrow(()->AiErrors.error("forbidden"));
        } else if (useMemory) {
            var recipes=candidates.stream().filter(entry->entry.kind()==Kind.RECIPE&&score(entry,normalized)>0)
                    .sorted(Comparator.<Entry>comparingInt(entry->score(entry,normalized)).reversed()).toList();
            if (!recipes.isEmpty() && (recipes.size()==1 || score(recipes.get(0),normalized)>score(recipes.get(1),normalized)))
                recipe=recipes.getFirst();
        }
        var notes=new ArrayList<Entry>();
        int used=recipe==null?0:recipe.title().length()+recipe.content().length()+200;
        if (useMemory) for (var entry:candidates.stream().filter(entry->entry.kind()!=Kind.RECIPE)
                .filter(entry->entry.keywords().isEmpty()||score(entry,normalized)>0)
                .sorted(Comparator.<Entry>comparingInt(entry->score(entry,normalized)).reversed()
                        .thenComparing(Entry::updatedAt,Comparator.reverseOrder())).toList()) {
            int length=entry.title().length()+entry.content().length()+100;
            if (notes.size()>=MAX_NOTES) break;
            if (used+length>MAX_REFERENCE) continue;
            notes.add(entry); used+=length;
        }
        return new Snapshot(revision,notes,recipe);
    }
}
