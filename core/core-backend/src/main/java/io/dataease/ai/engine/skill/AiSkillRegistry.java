package io.dataease.ai.engine.skill;

import io.dataease.ai.engine.runtime.AiToolProtocol;
import io.dataease.ai.support.AiErrors;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.Supplier;

/** Context-bound registry: an offered native definition is the only execution grant. */
public final class AiSkillRegistry {
    private AiSkillRegistry() {}

    public record NativeSkill(String id, String scene, String version, String name, String description,
                              Map<String, String> parameters, String retrySafety) {}
    public record Stage(String id, String title, String execution, String description) {}
    public record Workflow(String id, String version, List<Stage> stages) {
        public Workflow { stages = List.copyOf(stages); }
        public boolean includes(String stage) {
            return stages.stream().anyMatch(item -> item.id().equals(stage));
        }
        public String versionFor(NativeSkill skill) {
            return skill.version() + "/" + version;
        }
        /** Only edges between enabled stages survive recipe selection. Neither the model nor a
         * personal recipe can supply its own edges, executable stage or confirmation policy. */
        public Map<String,List<String>> dependencies() {
            var graph = new LinkedHashMap<String,List<String>>();
            for (var stage : stages) {
                var needs = switch (stage.id()) {
                    case "field-map" -> List.<String>of();
                    case "visual-reference" -> List.of("field-map");
                    case "chart-plan" -> List.of("field-map","visual-reference");
                    case "layout", "filters" -> List.of("chart-plan");
                    case "validate" -> List.of("chart-plan","layout","filters");
                    case "preview" -> List.of("validate");
                    case "draft" -> List.of("preview");
                    default -> throw AiErrors.error("unsupported");
                };
                graph.put(stage.id(),needs.stream().filter(this::includes).toList());
            }
            return Collections.unmodifiableMap(graph);
        }
    }

    // Java owns the finite executable stages; Markdown supplies descriptions, never code or permissions.
    private static final List<Stage> REPORT = List.of(
            new Stage("field-map", "字段映射", "AUTHORIZED_CONTEXT", "Identify dimensions and compatible metrics from currently authorized metadata."),
            new Stage("visual-reference", "参考图布局核对", "MODEL_AND_NATIVE", "Supply the screenshot's chart positions and flag unmatched components."),
            new Stage("chart-plan", "图表规划", "MODEL_AND_NATIVE", "Select native charts using the requested business measures and dimensions."),
            new Stage("layout", "布局和主题", "MODEL_AND_NATIVE", "Use bounded native layout, theme and palette; omit positions for automatic layout."),
            new Stage("filters", "筛选和联动", "MODEL_AND_NATIVE", "Only propose filters and linkage using explicitly supported fields and consistent business meaning."),
            new Stage("validate", "原生方案校验", "NATIVE_TOOL", "Call propose_dashboard and incorporate its validation response."),
            new Stage("preview", "授权查询预览", "USER_INTERFACE", "Preview via the existing permission-checked chart query APIs; never infer real values."),
            new Stage("draft", "创建未发布草稿", "EXPLICIT_CONFIRMATION", "Draft creation is a separate explicit native action; never publish automatically."));
    private static final Map<String,Stage> STAGES;
    static {
        var stages = new LinkedHashMap<String,Stage>();
        REPORT.forEach(stage -> stages.put(stage.id(),stage));
        STAGES = Map.copyOf(stages);
    }

    public static List<Stage> reportStages() { return REPORT; }

    public static Workflow workflow(String mode) {
        return workflow(mode,null);
    }
    public static Workflow workflow(String mode,List<String> selected) {
        if (mode==null||!Set.of("text","image","refine").contains(mode)) throw AiErrors.error("invalid");
        var required=selected==null?new HashSet<>(STAGES.keySet()):new HashSet<>(recipeStages(selected));
        if("image".equals(mode))required.add("visual-reference");
        else required.remove("visual-reference");
        var ordered=REPORT.stream().filter(stage->required.contains(stage.id())).toList();
        var selectedWorkflow = new Workflow("report-"+mode,"",ordered);
        return new Workflow(selectedWorkflow.id(),"3-"+hash(mode+"|"+ordered+"|"
                +selectedWorkflow.dependencies()).substring(0,12), ordered);
    }

    /** A recipe may choose optional stages, but cannot remove validation, add tools or bypass confirmation. */
    public static List<String> recipeStages(List<String> requested) {
        if (requested == null || requested.isEmpty()) throw AiErrors.error("invalid");
        if (requested.size() > REPORT.size() || new HashSet<>(requested).size() != requested.size()
                || requested.stream().anyMatch(id -> id == null || !STAGES.containsKey(id)))
            throw AiErrors.error("invalid");
        var required = new HashSet<>(requested);
        required.addAll(List.of("field-map","chart-plan","validate","preview","draft"));
        return REPORT.stream().map(Stage::id).filter(required::contains).toList();
    }

    public static List<AiToolProtocol.Definition> discover(String scene, List<AiToolProtocol.Definition> offered) {
        if (scene == null || scene.isBlank() || offered == null) throw AiErrors.error("invalid");
        var names = new HashSet<String>();
        for (var definition : offered) {
            if (definition == null || definition.name() == null
                    || !definition.name().matches("[A-Za-z0-9_-]{1,80}") || !names.add(definition.name())
                    || definition.retrySafety() == null) throw AiErrors.error("invalid");
        }
        return List.copyOf(offered);
    }

    public static AiToolProtocol.Definition require(String scene, List<AiToolProtocol.Definition> offered, String name) {
        return discover(scene,offered).stream().filter(definition -> definition.name().equals(name))
                .findFirst().orElseThrow(() -> AiErrors.error("unsupported"));
    }

    public static NativeSkill describe(String scene, AiToolProtocol.Definition definition) {
        String signature = definition.name()+"\n"+definition.description()+"\n"
                +new TreeMap<>(definition.parameters())+"\n"+definition.retrySafety();
        return new NativeSkill(scene+":"+definition.name(),scene,"1-"+hash(signature).substring(0,12),
                definition.name(),definition.description(),definition.parameters(),definition.retrySafety().name());
    }

    public static <T> T invoke(String scene, List<AiToolProtocol.Definition> offered,
                               AiToolProtocol.Definition expected, Runnable active, long deadline, Supplier<T> work) {
        if (!Objects.equals(require(scene,offered,expected.name()),expected)) throw AiErrors.error("scope_changed");
        check(active,deadline);
        T value=work.get();
        check(active,deadline);
        return value;
    }

    private static void check(Runnable active,long deadline) {
        active.run();
        if (System.currentTimeMillis() >= deadline) throw AiErrors.error("timeout");
    }

    public static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
