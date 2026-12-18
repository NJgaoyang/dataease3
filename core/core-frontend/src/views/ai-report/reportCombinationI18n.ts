import { useI18n } from 'vue-i18n'

const messages = {
  'zh-CN': {
    native: '转为原生可编辑图表',
    target: '选择同一数据集或已建好的关联数据集',
    warning:
      '请按原公式逐项映射。关联可能重复或漏掉明细，数据库的分组与舍入也可能不同。请对照独立计算和目标预览，保存后仅按目标数据集的权限和数据查询。',
    period: '各项期间不同，无法合并为同一个图表日期筛选。可继续使用独立组合，或统一期间后再转换。',
    group: '目标分组字段',
    date: '目标期间字段',
    map: '选择对应的物理字段',
    bar: '柱状图',
    line: '折线图',
    selector: '添加原生分组筛选器，联动本次图表',
    table: '同时添加指标构成表',
    preview: '预览原生计算',
    confirm: '我已核对目标字段、重复行、分组粒度和授权范围',
    apply: '确认预览并追加到编辑器',
    truncated: '预览仅显示前 50 行',
    failed: '无法生成原生图表，请检查权限、映射、日期和公式。未修改仪表板。',
    edit: '编辑已有组合指标',
    update: '更新当前组合指标（未保存）',
    saved: '已更新编辑器中的配置，请按原有流程保存。',
    stale: '组件已发生变化或不可编辑，请刷新后重试。',
    fresh: '新增组合指标'
  },
  tw: {
    native: '轉為原生可編輯圖表',
    target: '選擇同一資料集或已建立的關聯資料集',
    warning:
      '請按原公式逐項對應。關聯可能重複或遺漏明細，資料庫的分組及捨入也可能不同。請核對獨立計算和目標預覽，儲存後只按目標資料集的權限與資料查詢。',
    period: '各項期間不同，無法合併為同一個日期篩選。可繼續使用獨立組合，或統一期間後再轉換。',
    group: '目標分組欄位',
    date: '目標期間欄位',
    map: '選擇對應的實體欄位',
    bar: '柱狀圖',
    line: '折線圖',
    selector: '新增原生分組篩選器，連動本次圖表',
    table: '同時新增指標構成表',
    preview: '預覽原生計算',
    confirm: '已核對目標欄位、重複列、分組粒度及授權範圍',
    apply: '確認預覽並附加至編輯器',
    truncated: '預覽只顯示前 50 列',
    failed: '無法產生原生圖表，請檢查權限、對應、日期及公式。未修改儀表板。',
    edit: '編輯現有組合指標',
    update: '更新目前組合指標（未儲存）',
    saved: '已更新編輯器中的設定，請按原有流程儲存。',
    stale: '元件已發生變更或不可編輯，請重新整理後再試。',
    fresh: '新增組合指標'
  },
  en: {
    native: 'Convert to an editable native chart',
    target: 'Choose the same dataset or an existing joined dataset',
    warning:
      'Map each operand. Joins can duplicate or drop rows. Grouping and rounding may differ. Check both previews. The saved chart uses the target dataset and its permissions only.',
    period:
      'Different date windows cannot share a chart filter. Keep separate queries or align dates first.',
    group: 'Target group field',
    date: 'Target date field',
    map: 'Select the corresponding physical field',
    bar: 'Bar chart',
    line: 'Line chart',
    selector: 'Filter the new charts together with a native dropdown',
    table: 'Include a breakdown table',
    preview: 'Preview native calculation',
    confirm: 'I checked the mapping, duplicate rows, grouping and access scope',
    apply: 'Confirm preview and append to editor',
    truncated: 'Showing only the first 50 rows',
    failed: 'Check permissions, mappings, dates and the formula. No dashboard changes were made.',
    edit: 'Edit an existing combination',
    update: 'Update this combination in the draft',
    saved: 'Updated in the editor. Save the dashboard to keep these changes.',
    stale: 'The component has changed or cannot be edited. Refresh and try again.',
    fresh: 'New combination'
  }
}

export function useReportCombinationI18n() {
  return useI18n({
    useScope: 'local',
    fallbackLocale: 'en',
    fallbackWarn: false,
    missingWarn: false,
    messages
  })
}
