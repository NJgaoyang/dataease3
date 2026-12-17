package io.dataease.ai.scene.report;

import io.dataease.ai.scene.report.AiReportDetailJoinService.Request;
import io.dataease.ai.scene.report.AiReportDetailJoinService.Side;
import io.dataease.ai.support.AiErrors;
import io.dataease.api.dataset.union.*;
import io.dataease.extensions.datasource.dto.DatasetTableDTO;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;

import java.util.*;
import java.util.function.Supplier;

/** Rebuild the two source nodes for the native dataset editor. Never reuse query SQL, policy
 * predicates, output rows, aliases, source identifiers as new ids or any client-supplied table. */
final class AiReportJoinDataset {
    private AiReportJoinDataset() {}

    static boolean unfiltered(Request query) {
        return (query.left().filters() == null || query.left().filters().isEmpty())
                && (query.right().filters() == null || query.right().filters().isEmpty());
    }

    static boolean singleNode(DatasetGroupInfoDTO stored) {
        if (stored == null || stored.getUnion() == null || stored.getUnion().size() != 1) return false;
        var root = stored.getUnion().getFirst();
        return root != null && root.getCurrentDs() != null
                && (root.getChildrenDs() == null || root.getChildrenDs().isEmpty());
    }

    private static DatasetTableDTO table(DatasetGroupInfoDTO stored, Side side) {
        if (stored == null || stored.getId() == null || !stored.getId().toString().equals(side.datasetId())
                || !"dataset".equals(stored.getNodeType()) || Boolean.TRUE.equals(stored.getIsCross())
                || !singleNode(stored) || stored.getAllFields() == null)
            throw AiErrors.error("unsupported");
        var node = stored.getUnion().getFirst();
        var table = node.getCurrentDs();
        if (table.getId() == null || table.getDatasourceId() == null || table.getDatasourceId() <= 0
                || table.getInfo() == null || !("db".equalsIgnoreCase(table.getType())
                || "sql".equalsIgnoreCase(table.getType()))) throw AiErrors.error("unsupported");
        return table;
    }

    private static UnionDTO project(DatasetGroupInfoDTO stored, Side side, String prefix,
                                    List<DatasetTableFieldDTO> all, Supplier<Long> ids) {
        var original = table(stored, side);
        var node = new UnionDTO();
        var copy = new DatasetTableDTO();
        copy.setId(ids.get());
        copy.setName(original.getName());
        copy.setTableName(original.getTableName());
        copy.setDatasourceId(original.getDatasourceId());
        copy.setType(original.getType());
        copy.setInfo(original.getInfo());
        copy.setSqlVariableDetails(original.getSqlVariableDetails());
        copy.setIsCross(false);
        node.setCurrentDs(copy);
        node.setChildrenDs(new ArrayList<>());
        var projected = new ArrayList<DatasetTableFieldDTO>();
        var unique = new HashSet<String>();
        if (side.fields() == null || side.fields().isEmpty() || side.fields().size() > 8
                || !side.fields().getFirst().equals(side.key())) throw AiErrors.error("invalid");
        for (var id : side.fields()) {
            if (!unique.add(id)) throw AiErrors.error("invalid");
            var field = stored.getAllFields().stream().filter(f -> f.getId() != null
                    && f.getId().toString().equals(id)).findFirst().orElseThrow(() -> AiErrors.error("scope_changed"));
            if (!stored.getId().equals(field.getDatasetGroupId()) || !original.getId().equals(field.getDatasetTableId())
                    || field.getChartId() != null || !Boolean.TRUE.equals(field.getChecked())
                    || Boolean.TRUE.equals(field.getDesensitized()) || !Objects.equals(field.getExtField(), 0)
                    || field.getDeType() == null || !Set.of(0, 2, 3).contains(field.getDeType())
                    || !field.getDeType().equals(field.getDeExtractType()) || field.getOriginName() == null
                    || field.getOriginName().isBlank() || field.getName() == null || field.getName().isBlank())
                throw AiErrors.error("forbidden");
            var f = new DatasetTableFieldDTO();
            f.setId(ids.get());
            f.setDatasetTableId(copy.getId());
            f.setDatasourceId(copy.getDatasourceId());
            f.setOriginName(field.getOriginName());
            String label = prefix + (projected.size() + 1) + " · " + field.getName();
            if (label.length() > 100) label = label.substring(0, Character.isHighSurrogate(label.charAt(98)) ? 98 : 99) + "…";
            f.setName(label);
            f.setType(field.getType());
            f.setPrecision(field.getPrecision());
            f.setScale(field.getScale());
            f.setGroupType(field.getGroupType());
            f.setDeType(field.getDeType());
            f.setDeExtractType(field.getDeExtractType());
            f.setExtField(0);
            f.setChecked(true);
            f.setColumnIndex(all.size());
            projected.add(f);
            all.add(f);
        }
        node.setCurrentDsFields(projected);
        node.setCurrentDsField(projected.stream().map(DatasetTableFieldDTO::getId).toList());
        return node;
    }

    static DatasetGroupInfoDTO build(String name, Request request, DatasetGroupInfoDTO left,
                                     DatasetGroupInfoDTO right, Supplier<Long> ids) {
        if (!request.confirmed() || !unfiltered(request) || !Set.of("inner", "left").contains(request.mode())
                || request.left().datasetId().equals(request.right().datasetId())) throw AiErrors.error("invalid");
        var all = new ArrayList<DatasetTableFieldDTO>();
        var root = project(left, request.left(), "左", all, ids);
        var child = project(right, request.right(), "右", all, ids);
        var on = new UnionItemDTO();
        on.setParentField(root.getCurrentDsFields().getFirst());
        on.setCurrentField(child.getCurrentDsFields().getFirst());
        if (!root.getCurrentDs().getDatasourceId().equals(child.getCurrentDs().getDatasourceId())
                || !on.getParentField().getDeType().equals(on.getCurrentField().getDeType()))
            throw AiErrors.error("unsupported");
        var link = new UnionParamDTO();
        link.setUnionType(request.mode());
        link.setUnionFields(List.of(on));
        child.setUnionToParent(link);
        root.getChildrenDs().add(child);
        root.setAllChildCount(1);
        var target = new DatasetGroupInfoDTO();
        target.setPid(0L);
        target.setName(name);
        target.setLevel(1);
        target.setNodeType("dataset");
        target.setMode(0);
        target.setType("union");
        target.setIsCross(false);
        target.setUnion(List.of(root));
        target.setAllFields(all);
        return target;
    }
}
