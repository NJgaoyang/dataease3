package io.dataease.ai.scene.report;

import java.text.Normalizer;
import java.util.*;

/** Deterministic local metadata matching. No model calls, data rows, SQL or untrusted resource IDs. */
public final class AiReportDatasetRanker {
    private AiReportDatasetRanker(){}
    public record Candidate(String id,String name,List<String> labels){}
    public record Match(String id,String name,int score,List<String> matched){}
    static String normalize(String value){
        return Normalizer.normalize(Objects.toString(value,""),Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]","");
    }
    static int weight(String question,String label,int base){
        String term=normalize(label);
        if(term.length()<2||term.length()>128||!question.contains(term))return 0;
        return base+Math.min(12,term.length());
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
        result.sort(Comparator.comparingInt(Match::score).reversed().thenComparing(Match::name).thenComparing(Match::id));
        return result.stream().limit(5).toList();
    }
    public static List<String> shortlist(String question,List<Candidate> candidates){
        String q=normalize(question);
        return candidates.stream().sorted(Comparator.<Candidate>comparingInt(c->weight(q,c.name(),40)).reversed()
                .thenComparing(Candidate::name).thenComparing(Candidate::id)).limit(32).map(Candidate::id).toList();
    }
}
