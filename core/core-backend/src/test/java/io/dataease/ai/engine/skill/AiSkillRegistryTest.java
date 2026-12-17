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
}
