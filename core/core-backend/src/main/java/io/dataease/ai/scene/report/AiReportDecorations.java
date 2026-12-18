package io.dataease.ai.scene.report;

import io.dataease.api.ai.conversation.AiReportPlan;
import java.util.*;
import java.util.function.Supplier;

/**
 * Build only stock editor options after the browser's appearance defaults have passed validation.
 * Layer kinds, assets, IDs and content come from the server, never model-provided component JSON.
 */
final class AiReportDecorations {
    private AiReportDecorations() {}

    static Map<String,Object> chartStyle(Map<String,Object> source, AiReportPlan.Skin skin) {
        if (skin == null) return source;
        var style = new LinkedHashMap<>(source);
        var title = copy(source.get("text"));
        title.put("show", true);
        title.put("color", skin.titleColor());
        title.put("fontSize", skin.titleSize());
        title.put("fontFamily", skin.font());
        title.put("hPosition", skin.align());
        title.put("isBolder", skin.bold());
        style.put("text", title);
        return style;
    }

    static void panel(Map<String,Object> tile, AiReportPlan.Design design, int index, boolean screen) {
        var skin = design.skin();
        int group = -1;
        for (int i = 0; i < skin.groups().size(); i++) {
            if (skin.groups().get(i).contains(index)) group = i;
        }
        String accent = design.palette() == null ? skin.titleColor()
                : design.palette().get(Math.max(group, 0) % design.palette().size());
        var background = copy(tile.get("commonBackground"));
        background.put("backgroundColor", skin.panel());
        background.put("backgroundImageEnable", "board".equals(skin.frame()));
        background.put("innerImageColor", accent);
        background.put("borderRadius", Map.of("mode", "uniform", "topLeft", skin.radius()));
        tile.put("commonBackground", background);
        var style = copy(tile.get("style"));
        // Dashboard cells use the matrix and remain independent on mobile. Group is a screen layer.
        if ("line".equals(skin.frame()) || (!screen && group >= 0 && !"board".equals(skin.frame()))) {
            style.put("borderActive", true);
            style.put("borderWidth", 1);
            style.put("borderRadius", skin.radius());
            style.put("borderStyle", "solid");
            style.put("borderColor", accent);
        }
        tile.put("style", style);
    }

    private static Map<String,Object> copy(Object object) {
        if (!(object instanceof Map<?,?> source)) throw invalid();
        var map = new LinkedHashMap<String,Object>();
        source.forEach((key, value) -> map.put((String) key, value));
        return map;
    }

    private static Map<String,Object> layer(String kind, Long id, String name, String icon) {
        var layer = new LinkedHashMap<String,Object>();
        layer.put("id", id.toString());
        layer.put("component", kind);
        layer.put("innerType", kind);
        layer.put("name", name);
        layer.put("label", name);
        layer.put("icon", icon);
        layer.put("canvasId", "canvas-main");
        layer.put("isShow", true);
        layer.put("isLock", false);
        layer.put("isPlugin", false);
        layer.put("canvasActive", false);
        layer.put("editing", false);
        layer.put("category", "base");
        layer.put("groupStyle", Map.of());
        layer.put("matrixStyle", Map.of());
        layer.put("animations", List.of());
        var background = AiReportDraftService.background();
        background.put("backgroundColorSelect", false);
        background.put("innerPadding", Map.of("mode", "uniform", "top", 0));
        layer.put("commonBackground", background);
        return layer;
    }

    private static Map<String,Object> heading(AiReportPlan plan, boolean screen, Long id) {
        var skin = plan.design().skin();
        var title = layer("ScrollText", id, plan.name(), "scroll-text");
        // ScrollText accepts HTML in the native editor. This path always emits a single text node.
        title.put("propValue", plan.name().replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"));
        title.put("x", 1);
        title.put("y", 1);
        title.put("sizeX", 72);
        title.put("sizeY", 3);
        int width = screen ? 1888 : 1192;
        var style = new LinkedHashMap<String,Object>();
        style.put("left", screen ? 16 : 4);
        style.put("top", 4);
        style.put("width", width);
        style.put("height", screen ? 64 : 58);
        style.put("rotate", 0);
        style.put("opacity", 1);
        style.put("scrollSpeed", 0);
        style.put("fontSize", Math.min(skin.titleSize() + 6, (width - 24) / plan.name().length()));
        style.put("fontWeight", skin.bold() ? 700 : 400);
        style.put("letterSpacing", 0);
        style.put("padding", 4);
        style.put("verticalAlign", "middle");
        style.put("color", skin.titleColor());
        title.put("style", style);
        return title;
    }

    private static Map<String,Object> container(List<Map<String,Object>> children, Long id) {
        var group = layer("Group", id, "图表组", "group");
        group.put("expand", true);
        int x = 1920, y = 1080, right = 0, bottom = 0;
        for (var child : children) {
            var rect = copy(child.get("style"));
            x = Math.min(x, (int) rect.get("left"));
            y = Math.min(y, (int) rect.get("top"));
            right = Math.max(right, (int) rect.get("left") + (int) rect.get("width"));
            bottom = Math.max(bottom, (int) rect.get("top") + (int) rect.get("height"));
        }
        int width = right - x, height = bottom - y;
        if (width <= 0 || height <= 0 || x < 0 || y < 0 || right > 1920 || bottom > 1080) throw invalid();
        group.put("style", Map.of("left", x, "top", y, "width", width, "height", height, "rotate", 0, "opacity", 1));
        // Same relative coordinates and scaling fractions used by createGroupStyle in utils/style.ts.
        for (var child : children) {
            var style = copy(child.get("style"));
            int left = (int) style.get("left") - x, top = (int) style.get("top") - y;
            style.put("left", left);
            style.put("top", top);
            child.put("style", style);
            child.put("canvasId", "Group-" + id);
            child.put("groupStyle", Map.of("left", left / (double) width, "top", top / (double) height,
                    "width", (int) style.get("width") / (double) width,
                    "height", (int) style.get("height") / (double) height));
        }
        group.put("propValue", children);
        return group;
    }

    private static Long allocate(Set<Long> allocated, Supplier<Long> ids) {
        Long id = ids.get();
        if (id == null || id <= 0 || !allocated.add(id)) throw invalid();
        return id;
    }

    /** Called only on the verified native inventory of a new canvas. Wrappers have no ChartViewDTO. */
    static void wrap(AiReportPlan plan, List<Map<String,Object>> components, boolean screen,
                     Set<Long> allocated, Supplier<Long> ids) {
        var skin = plan.design().skin();
        var originals = Collections.newSetFromMap(new IdentityHashMap<Object,Boolean>());
        originals.addAll(components);
        if (screen && !skin.groups().isEmpty()) {
            var charts = components.stream().filter(c -> "UserView".equals(c.get("component"))).toList();
            var membership = new HashMap<Integer,List<Integer>>();
            for (var group : skin.groups()) for (int index : group) membership.put(index, group);
            components.removeIf(c -> "UserView".equals(c.get("component")));
            for (int i = 0; i < charts.size(); i++) {
                var group = membership.get(i);
                if (group == null) components.add(charts.get(i));
                else if (group.getFirst() == i) {
                    var children = group.stream().map(charts::get).toList();
                    components.add(container(children, allocate(allocated, ids)));
                }
            }
        }
        // No missing, duplicated or extra views, even after grouping non-consecutive chart indices.
        for (var layer : components) {
            if ("Group".equals(layer.get("component"))) {
                if (!(layer.get("propValue") instanceof List<?> children) || children.size() < 2) throw invalid();
                for (var child : children) if (!originals.remove(child)) throw invalid();
            } else if (!originals.remove(layer)) throw invalid();
        }
        if (!originals.isEmpty()) throw invalid();
        if (skin.heading()) components.addFirst(heading(plan, screen, allocate(allocated, ids)));
    }

    private static IllegalStateException invalid() {
        return new IllegalStateException("invalid native report decorations");
    }
}
