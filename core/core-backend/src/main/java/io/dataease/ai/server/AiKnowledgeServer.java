package io.dataease.ai.server;

import io.dataease.ai.engine.conversation.AiConversationManage;
import io.dataease.ai.engine.runtime.AiRuntimeManage;
import io.dataease.ai.engine.skill.AiSkillRegistry;
import io.dataease.ai.knowledge.AiKnowledgeService;
import io.dataease.ai.scene.report.AiReportCreateScene;
import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.support.AiErrors;
import io.dataease.api.ai.conversation.AiConversationDtos.Application;
import io.dataease.api.ai.knowledge.AiKnowledgeDtos.*;
import io.dataease.enterprise.security.EnterpriseEndpointAccess;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import java.util.*;

/** Private knowledge and separately managed dataset dictionaries. Session access only. */
@RestController
@RequestMapping("/ai/report/knowledge")
@EnterpriseEndpointAccess
public class AiKnowledgeServer {
    private final AiAccess access;
    private final AiRuntimeManage runtime;
    private final AiReportCreateScene reports;
    private final AiConversationManage conversations;
    private final AiKnowledgeService knowledge;

    public AiKnowledgeServer(AiAccess access,AiRuntimeManage runtime,AiReportCreateScene reports,
                             AiConversationManage conversations,AiKnowledgeService knowledge) {
        this.access=access;this.runtime=runtime;this.reports=reports;this.conversations=conversations;this.knowledge=knowledge;
    }
    private AiAccess.Identity owner() {
        var owner=access.capture();
        runtime.verifyUsage(owner);
        reports.requireUsage();
        return owner;
    }
    private String dataset(String value) {
        if (value==null||value.isBlank()) return null;
        if (!value.matches("[1-9][0-9]{0,18}")) throw AiErrors.error("invalid");
        try { reports.requireDataset(Long.valueOf(value)); }
        catch (NumberFormatException invalid) { throw AiErrors.error("invalid"); }
        return value;
    }
    public record Catalogue(List<AiSkillRegistry.NativeSkill> nativeSkills,List<AiSkillRegistry.Stage> stages) {}
    @GetMapping("/skills")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public Catalogue catalogue() {
        owner();
        return new Catalogue(AiSkillRegistry.discover(reports.code(),reports.tools()).stream()
                .map(definition->AiSkillRegistry.describe(reports.code(),definition)).toList(),AiSkillRegistry.reportStages());
    }
    @GetMapping
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public Profile list(@RequestParam(required=false) String datasetId) {
        var owner=owner();
        String scope=dataset(datasetId);
        var result=knowledge.list(owner,scope);
        dataset(scope);owner();
        return result;
    }
    @GetMapping("/privacy")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public Privacy privacy() {
        // No titles, datasets or counts, even if the AI switch or a dataset has been disabled.
        return knowledge.privacy(access.capture());
    }
    private String requiredDataset(String value) {
        String scope=dataset(value);
        if (scope==null) throw AiErrors.error("invalid");
        return scope;
    }
    @GetMapping("/dictionary")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public DictionaryView dictionary(@RequestParam String datasetId) {
        var owner=owner();
        var result=knowledge.dictionary(owner,requiredDataset(datasetId));
        requiredDataset(datasetId);
        if (!owner.equals(owner())) throw AiErrors.error("scope_changed");
        return result;
    }
    @PostMapping("/dictionary")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public DictionaryView publish(@Valid @RequestBody Mutation input,@RequestParam String datasetId) {
        return knowledge.publish(owner(),input,requiredDataset(datasetId));
    }
    @PostMapping("/dictionary/remove")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public DictionaryView unpublish(@Valid @RequestBody Remove input,@RequestParam String datasetId) {
        return knowledge.unpublish(owner(),input,requiredDataset(datasetId));
    }
    @PostMapping("/dictionary/subscription")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public Profile subscribe(@Valid @RequestBody Subscription input,@RequestParam String datasetId) {
        return knowledge.subscribe(owner(),input,requiredDataset(datasetId));
    }
    @PostMapping
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public Profile save(@Valid @RequestBody Mutation input,@RequestParam(required=false) String datasetId) {
        var owner=owner();
        String scope=dataset(datasetId);
        String target=dataset(input.datasetId());
        if (target!=null&&!Objects.equals(scope,target)) throw AiErrors.error("forbidden");
        return knowledge.save(owner,input,scope);
    }
    @PostMapping("/remove")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public Profile remove(@Valid @RequestBody Remove request,@RequestParam(required=false) String datasetId) {
        var owner=owner();
        String scope=dataset(datasetId);
        return knowledge.remove(owner,request,scope);
    }
    @PostMapping("/restore")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public Profile restore(@Valid @RequestBody Restore request,@RequestParam(required=false) String datasetId) {
        var owner=owner();
        return knowledge.restore(owner,request,dataset(datasetId));
    }
    @PostMapping("/clear")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public Profile clear(@Valid @RequestBody Clear request) {
        // Forgetting is an owner action even if the AI service or a dataset has been disabled.
        return knowledge.clear(access.capture(),request);
    }
    @PostMapping("/remember")
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public Profile remember(@Valid @RequestBody Remember request) {
        var owner=owner();
        var result=conversations.checkApplication(request.sessionId(),request.executionId(),
                new Application(request.contextVersion(),request.draftVersion()));
        if (!"REPORT_SUGGESTION".equals(result.type())||result.reportPlan()==null) throw AiErrors.error("invalid");
        String scope=dataset(result.resourceId());
        var plan=result.reportPlan();
        // Store only validated, generic appearance intent, never field IDs, labels, filters, formulas or query results.
        var types=new TreeMap<String,Long>();
        plan.charts().forEach(chart->types.merge(chart.type(),1L,Long::sum));
        String text="Preferred chart mix: "+types+". Layout columns: "+Objects.toString(plan.columns(),"automatic")
                +". Selector count: "+(plan.selectors()==null?0:plan.selectors().size())+".";
        if (plan.design()!=null)
            text+=" Theme: "+plan.design().theme()+". Palette: "+Objects.toString(plan.design().palette(),"default")+".";
        return knowledge.save(owner,new Mutation(request.expectedRevision(),null,Kind.PREFERENCE,
                request.title(),text,scope,List.of(),List.of(),true),scope);
    }
}
