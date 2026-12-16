<script setup lang="ts">
import CommonAttr from '@/custom-component/common/CommonAttr.vue'
import { computed, toRefs } from 'vue'
import CollapseSwitchItem from '@/components/collapse-switch-item/src/CollapseSwitchItem.vue'
import { snapshotStoreWithOut } from '@/store/modules/data-visualization/snapshot'
import { useI18n } from '@/hooks/web/useI18n'
import { COLOR_PANEL } from '@/views/chart/components/editor/util/chart'
import { resolveTabHeading, type TabHeading } from './tabHeading'
import { dvMainStoreWithOut } from '@/store/modules/data-visualization/dvMain'
import { storeToRefs } from 'pinia'

const props = withDefaults(
  defineProps<{
    themes?: EditorTheme
  }>(),
  {
    themes: 'dark'
  }
)

const { themes } = toRefs(props)
const dvMainStore = dvMainStoreWithOut()
const { curComponent, mobileInPc } = storeToRefs(dvMainStore)
const snapshotStore = snapshotStoreWithOut()
const { t } = useI18n()
const resolved = computed(() => resolveTabHeading(curComponent.value, themes.value === 'dark'))
const heading = computed(() => resolved.value.config)
const updateHeading = (patch: Partial<TabHeading>) => {
  curComponent.value.tabHeading = { ...heading.value, ...patch }
  snapshotStore.recordSnapshotCache('tabHeading')
}
</script>

<template>
  <div class="attr-list de-collapse-style">
    <CommonAttr
      :themes="themes"
      :element="curComponent"
      :background-color-picker-width="197"
      :background-border-select-width="197"
    >
      <collapse-switch-item
        v-if="curComponent && !mobileInPc"
        name="tabHeading"
        :themes="themes"
        :title="t('visualization.show_tab_heading')"
        :model-value="heading.enabled"
        @update:model-value="enabled => updateHeading({ enabled })"
      >
        <div v-if="heading.enabled" class="tab-heading-settings">
          <el-input
            :effect="themes"
            size="small"
            :model-value="heading.text"
            :placeholder="resolved.fallback || t('visualization.input_title')"
            :aria-label="t('chart.title')"
            maxlength="100"
            clearable
            @update:model-value="text => updateHeading({ text })"
          />
          <div class="tab-heading-tools">
            <el-color-picker
              :effect="themes"
              :title="t('chart.text_color')"
              :model-value="heading.color"
              :predefine="COLOR_PANEL"
              is-custom
              @change="color => updateHeading({ color })"
            />
            <el-input-number
              size="small"
              :effect="themes"
              :title="t('chart.font_size')"
              :min="10"
              :max="60"
              :precision="0"
              controls-position="right"
              :model-value="heading.fontSize"
              @change="fontSize => updateHeading({ fontSize: fontSize ?? 16 })"
            />
            <el-checkbox
              :effect="themes"
              :model-value="heading.bold"
              @change="value => updateHeading({ bold: !!value })"
              >{{ t('chart.bolder') }}</el-checkbox
            >
            <el-select
              size="small"
              :effect="themes"
              :model-value="heading.align"
              @change="align => updateHeading({ align })"
            >
              <el-option value="left" :label="t('chart.table_align_left')" />
              <el-option value="center" :label="t('chart.table_align_center')" />
              <el-option value="right" :label="t('chart.table_align_right')" />
            </el-select>
          </div>
        </div>
      </collapse-switch-item>
    </CommonAttr>
  </div>
</template>

<style lang="less" scoped>
.tab-heading-settings {
  display: grid;
  gap: 8px;
}
.tab-heading-tools {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;

  .ed-input-number {
    width: 82px;
  }
  .ed-checkbox {
    margin: 0;
  }
  .ed-select {
    width: 100px;
  }
}
.content {
  width: 100%;
  font-size: 12px;
  padding: 10px;
}

.de-collapse-style {
  :deep(.ed-collapse-item__header) {
    height: 36px !important;
    line-height: 36px !important;
    font-size: 12px !important;
    padding: 0 !important;
    font-weight: 500 !important;

    .ed-collapse-item__arrow {
      margin: 0 6px 0 8px;
    }
  }
  :deep(.ed-collapse-item__content) {
    padding: 16px 8px 0;
  }
  :deep(.ed-form-item) {
    display: block;
    margin-bottom: 8px;
  }
  :deep(.ed-form-item__label) {
    justify-content: flex-start;
  }
}

:deep(.ed-textarea__inner) {
  color: #ffffff;
  background-color: #000000;
}
</style>
