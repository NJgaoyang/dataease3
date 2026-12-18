package io.dataease.ai.scene.report;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/** Deterministic local metadata matching. No model calls, data rows, SQL or untrusted resource IDs. */
public final class AiReportDatasetRanker {
    private AiReportDatasetRanker(){}
    public static final int PAGE_SIZE = 32;
    private static final Pattern PUNCTUATION = Pattern.compile("[^\\p{L}\\p{N}]");
    private static final Pattern SEPARATOR = Pattern.compile("[,，、;；|\\r\\n]+");
    private static final Comparator<Match> ORDER = Comparator.comparingInt(Match::score).reversed()
            .thenComparing(Match::name).thenComparing(Match::id);
    public record Candidate(String id,String name,List<String> labels){}
    public record Match(String id,String name,int score,List<String> matched){}
    public record Page(List<Match> matches, String revision) {
        public Page { matches = List.copyOf(matches); }
    }
    static String normalize(String value){
        return PUNCTUATION.matcher(Normalizer.normalize(Objects.toString(value,""),Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT)).replaceAll("");
    }
    static int weight(String question,String label,int base){
        if (label == null || label.length() > 512) return 0;
        String term=normalize(label);
        if(term.length()<2||term.length()>128||!question.contains(term))return 0;
        return base+Math.min(12,term.length());
    }
    /** At most one hit per physical field, even when several synonyms occur in the question. */
    static String matchingLabel(String normalizedQuestion, String displayName, boolean confirmed,
                                String businessName, String aliases) {
        String best = displayName;
        int score = weight(normalizedQuestion, best, 5);
        if (confirmed) {
            int value = weight(normalizedQuestion, businessName, 5);
            if (value > score) {
                score = value;
                best = businessName;
            }
            if (aliases != null && aliases.length() <= 1000) {
                for (String alias : SEPARATOR.split(aliases)) {
                    value = weight(normalizedQuestion, alias, 5);
                    if (value > score) {
                        score = value;
                        best = alias.strip();
                    }
                }
            }
        }
        return score > 0 ? best : null;
    }
    public static List<Match> rank(String question,List<Candidate> candidates){
        String q=normalize(question);
        if(q.isEmpty())return List.of();
        var result=new ArrayList<Match>();
        for(var candidate:candidates){
            int score=weight(q,candidate.name(),40);
            var matched=new LinkedHashSet<String>();
            if(score>0)matched.add(candidate.name());
            var seen=new HashSet<String>();
            for(String label:candidate.labels()){
                int value=weight(q,label,5);
                if(value>0&&seen.add(normalize(label))){
                    score+=value;
                    if(matched.size()<5)matched.add(label);
                }
            }
            if(score>0)result.add(new Match(candidate.id(),candidate.name(),score,List.copyOf(matched)));
        }
        return top(result);
    }
    /** The top five across a union are contained in the union of each page's top five. */
    static List<Match> top(List<Match> matches) {
        return matches.stream().sorted(ORDER).limit(5).toList();
    }
    public static List<String> shortlist(String question,List<Candidate> candidates){
        String q=normalize(question);
        return candidates.stream().sorted(Comparator.<Candidate>comparingInt(c->weight(q,c.name(),40)).reversed()
                .thenComparing(Candidate::name).thenComparing(Candidate::id)).map(Candidate::id).toList();
    }
}
