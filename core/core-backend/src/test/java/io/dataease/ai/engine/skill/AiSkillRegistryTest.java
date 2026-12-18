package io.dataease.ai.engine.skill;

import io.dataease.ai.engine.runtime.AiToolProtocol;
import io.dataease.ai.support.AiErrors;
import io.dataease.testutil.MessageSourceTestSupport;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class AiSkillRegistryTest extends MessageSourceTestSupport {
    private final AiToolProtocol.Definition tool=new AiToolProtocol.Definition("propose_dashboard","Validate",Map.of("plan","JSON"),AiToolProtocol.RetrySafety.READ_ONLY);
    @Test void contextBoundRegistrationAndSignature() {
        assertEquals(tool,AiSkillRegistry.require("report-create",List.of(tool),tool.name()));
        assertThrows(AiErrors.Failure.class,()->AiSkillRegistry.require("report-create",List.of(),tool.name()));
        assertThrows(AiErrors.Failure.class,()->AiSkillRegistry.discover("report-create",List.of(tool,tool)));
        var descriptor=AiSkillRegistry.describe("report-create",tool);
        assertEquals(descriptor,AiSkillRegistry.describe("report-create",tool));
        assertNotEquals(descriptor.version(),AiSkillRegistry.describe("report-create",new AiToolProtocol.Definition(tool.name(),"Updated",tool.parameters(),tool.retrySafety())).version());
    }
    @Test void preservesRequiredStagesAndRestrictsImageMode() {
        var image=AiSkillRegistry.workflow("image",List.of("layout"));
        var text=AiSkillRegistry.workflow("text",List.of("layout","visual-reference"));
        var ids=image.stages().stream().map(AiSkillRegistry.Stage::id).toList();
        assertEquals(List.of("field-map","visual-reference","chart-plan","layout","validate","preview","draft"),ids);
        assertFalse(text.stages().stream().anyMatch(s->s.id().equals("visual-reference")));
        assertNotEquals(image.version(),text.version());
        assertTrue(image.includes("visual-reference"));
        assertFalse(image.includes("filters"));
        var skill=AiSkillRegistry.describe("report-create",tool);
        assertNotEquals(image.versionFor(skill),text.versionFor(skill));
        assertTrue(image.versionFor(skill).startsWith(skill.version()));
        assertThrows(AiErrors.Failure.class,()->AiSkillRegistry.recipeStages(List.of("arbitrary_sql")));
        assertThrows(AiErrors.Failure.class,()->AiSkillRegistry.workflow("other"));
    }
    @Test void deadlineAndCancellationPreventInvocationOrDelivery() {
        var calls=new AtomicInteger(); var checks=new AtomicInteger();
        assertThrows(AiErrors.Failure.class,()->AiSkillRegistry.invoke("report-create",List.of(tool),tool,()->{},0,()->calls.incrementAndGet()));
        assertEquals(0,calls.get());
        assertThrows(AiErrors.Failure.class,()->AiSkillRegistry.invoke("report-create",List.of(tool),tool,()->{
            if(checks.incrementAndGet()==2)throw AiErrors.error("cancelled");
        },Long.MAX_VALUE,()->calls.incrementAndGet()));
        assertEquals(1,calls.get());
        assertEquals("ok",AiSkillRegistry.invoke("report-create",List.of(tool),tool,()->{},Long.MAX_VALUE,()->"ok"));
    }

    @Test void executesTheCanonicalGraphAndStopsBeforeEitherUserAction() {
        var workflow = AiSkillRegistry.workflow("image",List.of("layout","filters"));
        assertEquals(List.of("field-map","visual-reference"),workflow.dependencies().get("chart-plan"));
        assertEquals(List.of("chart-plan","layout","filters"),workflow.dependencies().get("validate"));
        var calls = new ArrayList<String>();
        var handlers = new HashMap<String,java.util.function.UnaryOperator<String>>();
        for (String id : List.of("filters","layout","field-map","validate","chart-plan","visual-reference"))
            handlers.put(id,value -> { calls.add(id); return value + "/" + id; });
        var events = new ArrayList<AiSkillRun.Transition>();
        assertEquals("input/field-map/visual-reference/chart-plan/layout/filters/validate",
                AiSkillRun.plan(workflow,"input",handlers,()->{},Long.MAX_VALUE,events::add));
        assertEquals(6,calls.size());
        assertEquals(12,events.size());
        assertEquals("SUCCEEDED",events.getLast().status());
        assertEquals(events.getFirst().id(),events.get(1).id());
        assertNotEquals(events.getFirst().id(),events.getLast().id());
        handlers.put("draft",value -> { fail("draft action must not run"); return value; });
        assertThrows(AiErrors.Failure.class,()->AiSkillRun.plan(workflow,"",handlers,()->{},Long.MAX_VALUE,events::add));
        assertEquals(6,calls.size());
    }

    @Test void missingDependencyChangedSignatureAndCancellationFailClosed() {
        var workflow = AiSkillRegistry.workflow("text",List.of("chart-plan"));
        var handlers = new HashMap<String,java.util.function.UnaryOperator<String>>();
        var calls = new AtomicInteger();
        handlers.put("field-map",value -> { calls.incrementAndGet(); return "mapped"; });
        handlers.put("validate",value -> { fail("validation should not run"); return value; });
        var events = new ArrayList<AiSkillRun.Transition>();
        assertThrows(AiErrors.Failure.class,()->AiSkillRun.plan(workflow,"",handlers,()->{},Long.MAX_VALUE,events::add));
        handlers.put("chart-plan",value -> value);
        var stale = new AiSkillRegistry.Workflow(workflow.id(),"old",workflow.stages());
        assertThrows(AiErrors.Failure.class,()->AiSkillRun.plan(stale,"",handlers,()->{},Long.MAX_VALUE,events::add));
        assertThrows(AiErrors.Failure.class,()->AiSkillRun.plan(workflow,"",handlers,()->{},0,events::add));
        assertEquals(0,calls.get());
        assertTrue(events.isEmpty());
        var failure = assertThrows(AiErrors.Failure.class,()->AiSkillRun.plan(workflow,"",handlers,()-> {
            if (calls.get() > 0) throw AiErrors.error("cancelled");
        },Long.MAX_VALUE,events::add));
        assertEquals("cancelled",failure.safeCode());
        assertEquals(List.of("RUNNING","CANCELLED"),events.stream().map(AiSkillRun.Transition::status).toList());
    }
}
