package io.dataease.ai.scene.report;

import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.support.AiErrors;
import org.springframework.stereotype.Component;
import java.util.*;

/** Ephemeral, one-use handoff of explicitly authorized aggregate results to a model scene. */
@Component
public class AiReportAnalysisRegistry {
    static final long TTL=5*60*1000L;
    private static final int MAX=200,PER_OWNER=4;
    public record Entry(AiAccess.Identity owner,String datasetId,String revision,long expiresAt,
                        AiReportPreviewService.Preview evidence) implements io.dataease.ai.engine.conversation.AiConversationScene.SceneState {}
    private final Map<String,Entry> entries=new HashMap<>();
    public synchronized String register(AiAccess.Identity owner,String dataset,String revision,AiReportPreviewService.Preview preview) {
        long now=System.currentTimeMillis();
        entries.values().removeIf(entry->entry.expiresAt()<=now);
        if(entries.size()>=MAX||entries.values().stream().filter(e->e.owner().equals(owner)).count()>=PER_OWNER)
            throw AiErrors.error("concurrency");
        String key=UUID.randomUUID().toString();
        entries.put(key,new Entry(owner,dataset,revision,now+TTL,aggregate(preview)));
        return key;
    }
    public synchronized Entry claim(String key,AiAccess.Identity owner,String dataset) {
        var entry=entries.get(key);
        if(entry==null||entry.expiresAt()<=System.currentTimeMillis()||!entry.owner().equals(owner)
                ||!entry.datasetId().equals(dataset))throw AiErrors.error("forbidden");
        entries.remove(key);
        return entry;
    }
    static AiReportPreviewService.Preview aggregate(AiReportPreviewService.Preview preview) {
        if(preview==null||"table-info".equals(preview.type())||preview.columns().isEmpty()||preview.columns().size()>5)
            throw AiErrors.error("invalid");
        long metrics=preview.columns().stream().filter(AiReportPreviewService.Column::metric).count();
        if(metrics<1||metrics>4||preview.columns().size()-metrics>1||
                metrics>1&&!AiReportNativeComponents.acceptsAxes(preview.type(),
                        preview.columns().size()-(int)metrics,(int)metrics))
            throw AiErrors.error("invalid");
        var rows=new ArrayList<List<String>>();
        for(var row:preview.rows().stream().limit(20).toList()){
            if(row.size()!=preview.columns().size())throw AiErrors.error("invalid");
            var cells=new ArrayList<String>();
            for(int i=0;i<row.size();i++){
                String cell=row.get(i);
                // Numeric cells are exact or omitted, never truncated into a different number.
                if(preview.columns().get(i).metric()){
                    if(cell!=null&&AiReportNumbers.number(cell)==null)throw AiErrors.error("invalid");
                    cells.add(cell);
                }
                else cells.add(cell!=null&&cell.length()>100?cell.substring(0,100)+"…":cell);
            }
            rows.add(Collections.unmodifiableList(cells));
        }
        return new AiReportPreviewService.Preview(preview.title(),preview.type(),preview.columns(),List.copyOf(rows),
                preview.limitReached()||preview.rows().size()>20);
    }
}
