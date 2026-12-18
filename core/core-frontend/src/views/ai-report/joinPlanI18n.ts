import { useI18n } from 'vue-i18n'

const messages = {
  'zh-CN': {
    library: '我的关联方案',
    filter: '添加筛选条件',
    load: '载入',
    remove: '删除',
    deleteConfirm: '删除所选个人关联方案？',
    name: '方案或新数据集名称',
    save: '保存个人方案',
    create: '创建原生联合数据集',
    saved: '已保存。重开时会重新验证权限，请核对条件再查询。',
    restored: '已载入关联条件，请重新确认字段含义后查询。',
    personal:
      '保存关联字段、连接类型和筛选值，仅本人在当前组织可用。最多保留 50 项，不保存查询结果。',
    native:
      '仅支持同源、单节点、无临时筛选的两个数据集。将按原始表或稳定 SQL 重新建模，在组织根目录创建独立可编辑数据集，按新数据集权限访问，不继承原数据集的行列规则。确认有权创建并已核对授权范围？',
    failed: '操作未完成。请检查授权、名称、方案数量和数据集结构后重新查询。',
    unavailable: '无法载入。请检查数据集、字段及当前权限。',
    hint: '在同一 StarRocks 数据源内关联，两侧先应用行列权限。预览最多 200 行，顺序不固定，结果不会发送给模型。'
  },
  tw: {
    library: '我的關聯方案',
    filter: '加入篩選條件',
    load: '載入',
    remove: '刪除',
    deleteConfirm: '刪除所選個人關聯方案？',
    name: '方案或新資料集名稱',
    save: '儲存個人方案',
    create: '建立原生聯合資料集',
    saved: '已儲存。重開時將重新驗證權限，請核對條件再查詢。',
    restored: '已載入關聯條件，請重新確認欄位含義後查詢。',
    personal:
      '儲存關聯欄位、連接類型和篩選值，限本人在目前組織使用。最多保留 50 項，不儲存查詢結果。',
    native:
      '僅支援同源、單節點、無臨時篩選的兩個資料集。將按原始表或穩定 SQL 重新建模，在組織根目錄建立獨立可編輯資料集，依新資料集權限存取，不繼承原資料集的列欄規則。確認有權建立且已核對授權範圍？',
    failed: '操作未完成。請檢查授權、名稱、方案數量及資料集結構後重新查詢。',
    unavailable: '無法載入。請檢查資料集、欄位及目前權限。',
    hint: '在同一 StarRocks 資料來源內關聯，兩側先套用列欄權限。預覽最多 200 列，順序不固定，結果不會傳送給模型。'
  },
  en: {
    library: 'My join plans',
    filter: 'Add filter',
    load: 'Load',
    remove: 'Delete',
    deleteConfirm: 'Delete the selected personal join plan?',
    name: 'Plan or new dataset name',
    save: 'Save personal plan',
    create: 'Create native dataset',
    saved: 'Saved. Access will be checked again when loading the plan.',
    restored: 'Review and confirm the join keys before querying again.',
    personal:
      'Save up to 50 private plans in this organization. Only field references, join settings and filter values are saved.',
    native:
      'Only two single-node datasets on one source without temporary filters are supported. An independent editable dataset will be created at the organization root from physical tables or stable SQL. It uses new access rules and does not inherit the old row or column policies. Confirm authorization and scope?',
    failed: 'Check access, name, saved plan limit and dataset structure before querying again.',
    unavailable: 'Check the datasets, fields and current access.',
    hint: 'StarRocks joins two authorized inputs after applying row and column rules. At most 200 unsorted preview rows are shown locally.'
  }
}

export const useJoinPlanI18n = () =>
  useI18n({ useScope: 'local', fallbackLocale: 'en', missingWarn: false, messages })
