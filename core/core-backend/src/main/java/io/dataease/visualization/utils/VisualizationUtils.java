package io.dataease.visualization.utils;

import com.fasterxml.jackson.databind.JsonNode;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.utils.JsonUtil;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

public class VisualizationUtils {

    public static Set<Long> activeChartIds(String componentData) {
        return viewIds(componentData, false, false);
    }

    /** 需要随画布保存、回读的视图 ID：查询组件的自定义样式存放在视图上，不能按图表过滤掉。 */
    public static Set<Long> canvasViewIds(String componentData) {
        return viewIds(componentData, true, false);
    }

    public static Set<Long> visibleExportChartIds(String componentData) {
        return viewIds(componentData, false, true);
    }

    private static Set<Long> viewIds(String componentData, boolean includeQuery, boolean visibleOnly) {
        Set<Long> ids = new LinkedHashSet<>();
        if (componentData == null || componentData.isBlank()) {
            return ids;
        }
        JsonNode components = JsonUtil.parseObject(componentData, JsonNode.class);
        if (components == null || !components.isArray()) {
            throw DEException.of(ErrorCategory.VALIDATION, "i18n_error_invalid_parameter");
        }
        collectViewIds(components, ids, includeQuery, visibleOnly);
        return ids;
    }

    private static void collectViewIds(JsonNode components, Set<Long> ids, boolean includeQuery, boolean visibleOnly) {
        if (!components.isArray()) {
            return;
        }
        for (JsonNode component : components) {
            if (visibleOnly && (component.path("dashboardHidden").asBoolean()
                    || !component.path("isShow").asBoolean(true)
                    || "hidden".equals(component.path("category").asText()))) continue;
            switch (component.path("component").asText()) {
                case "VQuery" -> {
                    if (includeQuery) {
                        addViewId(component, ids);
                    }
                }
                case "UserView" -> {
                    String innerType = component.path("innerType").asText();
                    if (visibleOnly && ("picture-group".equals(innerType) || "rich-text".equals(innerType))) continue;
                    if (includeQuery || !"VQuery".equals(innerType)) {
                        addViewId(component, ids);
                    }
                }
                case "Group" -> collectViewIds(component.path("propValue"), ids, includeQuery, visibleOnly);
                case "DeTabs", "DeScreen" -> {
                    JsonNode tabs = component.path("propValue");
                    if (tabs.isArray()) {
                        for (JsonNode tab : tabs) {
                            if (!visibleOnly || !tab.path("hidden").asBoolean()) {
                                collectViewIds(tab.path("componentData"), ids, includeQuery, visibleOnly);
                            }
                        }
                    }
                }
                default -> {
                }
            }
        }
    }

    private static void addViewId(JsonNode component, Set<Long> ids) {
        Long id = chartId(component.path("id"));
        if (id != null) {
            ids.add(id);
        }
    }

    private static Long chartId(JsonNode id) {
        if (id.isIntegralNumber() && id.canConvertToLong()) {
            return id.longValue();
        }
        if (id.isTextual()) {
            try {
                return Long.valueOf(id.textValue());
            } catch (NumberFormatException ignored) {
                // Unsaved components can have temporary IDs.
            }
        }
        return null;
    }

    /** Remap only canvas view identities and persisted filter bindings, never display text or field IDs. */
    public static String remapCanvasViewIds(String componentData, Map<Long, Long> ids) {
        if (componentData == null || componentData.isBlank() || ids.isEmpty()) return componentData;
        JsonNode components = JsonUtil.parseObject(componentData, JsonNode.class);
        if (components == null || !components.isArray()) {
            throw DEException.of(ErrorCategory.VALIDATION, "i18n_error_invalid_parameter");
        }
        remapComponents(components, ids);
        return components.toString();
    }

    private static void remapComponents(JsonNode components, Map<Long, Long> ids) {
        if (!components.isArray()) return;
        for (JsonNode node : components) {
            if (!(node instanceof com.fasterxml.jackson.databind.node.ObjectNode component)) continue;
            switch (component.path("component").asText()) {
                case "UserView", "VQuery" -> {
                    remapProperty(component, "id", ids);
                    if ("VQuery".equals(component.path("component").asText())
                            || "VQuery".equals(component.path("innerType").asText())) {
                        JsonNode conditions = component.path("propValue");
                        if (conditions.isArray()) conditions.forEach(condition -> {
                            if (condition instanceof com.fasterxml.jackson.databind.node.ObjectNode obj) {
                                if (obj.path("checkedFields") instanceof com.fasterxml.jackson.databind.node.ArrayNode array) {
                                    for (int i = 0; i < array.size(); i++) array.set(i, remappedId(array.get(i), ids));
                                }
                                for (String field : java.util.List.of("checkedFieldsMap", "checkedFieldsMapArr",
                                        "checkedFieldsMapStart", "checkedFieldsMapEnd", "checkedFieldsMapArrNum",
                                        "checkedFieldsMapStartNum", "checkedFieldsMapEndNum", "parametersArr")) {
                                    if (obj.path(field) instanceof com.fasterxml.jackson.databind.node.ObjectNode map) {
                                        var replacement = map.objectNode();
                                        map.fields().forEachRemaining(entry -> {
                                            Long old = chartId(com.fasterxml.jackson.databind.node.TextNode.valueOf(entry.getKey()));
                                            Long target = old == null ? null : ids.get(old);
                                            replacement.set(target == null ? entry.getKey() : target.toString(), entry.getValue());
                                        });
                                        obj.set(field, replacement);
                                    }
                                }
                                if (obj.path("field") instanceof com.fasterxml.jackson.databind.node.ObjectNode field) {
                                    remapProperty(field, "chartId", ids);
                                }
                            }
                        });
                    }
                }
                case "Group" -> remapComponents(component.path("propValue"), ids);
                case "DeTabs", "DeScreen" -> {
                    JsonNode tabs = component.path("propValue");
                    if (tabs.isArray()) tabs.forEach(tab -> remapComponents(tab.path("componentData"), ids));
                }
                default -> { }
            }
        }
    }

    private static void remapProperty(com.fasterxml.jackson.databind.node.ObjectNode node,
                                      String property, Map<Long, Long> ids) {
        if (node.has(property)) node.set(property, remappedId(node.get(property), ids));
    }

    private static JsonNode remappedId(JsonNode node, Map<Long, Long> ids) {
        Long source = chartId(node);
        Long target = source == null ? null : ids.get(source);
        if (target == null) return node;
        return node.isTextual() ? com.fasterxml.jackson.databind.node.TextNode.valueOf(target.toString())
                : com.fasterxml.jackson.databind.node.LongNode.valueOf(target);
    }

    public static Map<Long, String> viewTransToStr(Map<Long, ChartViewDTO> source) {
        Map<Long, String> result = new HashMap<>();
        source.forEach((key, value) -> {
            result.put(key, (String) JsonUtil.toJSONString(value));
        });
        return result;
    }

    public static Map<Long, ChartViewDTO> viewTransToObj(Map<Long, String> source) {
        Map<Long, ChartViewDTO> result = new HashMap<>();
        source.forEach((key, value) -> {
            result.put(key, JsonUtil.parseObject(value, ChartViewDTO.class));
        });
        return result;
    }
}
