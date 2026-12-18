<script setup lang="ts">
import { computed, ref } from 'vue'
import { fits } from './reportImage'
import type { ReportRegion } from './reportImage'
import { useReportImageI18n } from './reportImageI18n'

const props = defineProps<{
  image: string
  width: number
  height: number
  modelValue: ReportRegion
  overlays?: ReportRegion[]
  active?: number
}>()
const emit = defineEmits<{ (event: 'update:modelValue', value: ReportRegion): void }>()
const { t } = useReportImageI18n()
const attributes = ['x', 'y', 'width', 'height'] as const
const start = ref<{ x: number; y: number; id: number }>()
const valid = computed(() => fits(props.modelValue, props.width, props.height))

const style = (rect: ReportRegion) => ({
  left: (rect.x / props.width) * 100 + '%',
  top: (rect.y / props.height) * 100 + '%',
  width: (rect.width / props.width) * 100 + '%',
  height: (rect.height / props.height) * 100 + '%'
})
const point = (event: PointerEvent) => {
  const box = (event.currentTarget as HTMLElement).getBoundingClientRect()
  const fraction = (v: number) => Math.max(0, Math.min(1, v))
  return {
    x: Math.round(fraction((event.clientX - box.left) / box.width) * props.width),
    y: Math.round(fraction((event.clientY - box.top) / box.height) * props.height)
  }
}
const begin = (event: PointerEvent) => {
  if (!event.isPrimary || event.button !== 0) return
  ;(event.currentTarget as HTMLElement).setPointerCapture(event.pointerId)
  start.value = { ...point(event), id: event.pointerId }
}
const drag = (event: PointerEvent) => {
  const first = start.value
  if (!first || event.pointerId !== first.id) return
  const last = point(event)
  if (last.x === first.x || last.y === first.y) return
  emit('update:modelValue', {
    x: Math.min(first.x, last.x),
    y: Math.min(first.y, last.y),
    width: Math.abs(first.x - last.x),
    height: Math.abs(first.y - last.y)
  })
}
const edit = (key: keyof ReportRegion, event: Event) => {
  const input = event.target as HTMLInputElement
  emit('update:modelValue', { ...props.modelValue, [key]: input.valueAsNumber })
}
</script>

<template>
  <div class="region-editor">
    <div
      class="reference"
      @pointerdown.prevent="begin"
      @pointermove="drag"
      @lostpointercapture="start = undefined"
      @pointercancel="start = undefined"
    >
      <img :src="image" :alt="t('reference')" draggable="false" />
      <span v-for="(box, index) in overlays" :key="index" class="box" :style="style(box)">
        <b>{{ index + 1 }}</b>
      </span>
      <span v-if="valid" class="selection" :style="style(modelValue)">
        <b v-if="active != null">{{ active + 1 }}</b>
      </span>
    </div>
    <div class="coordinates">
      <label v-for="key in attributes" :key="key">
        {{ t(key) }}
        <input
          type="number"
          :min="key === 'x' || key === 'y' ? 0 : 1"
          :max="key === 'x' || key === 'width' ? width : height"
          :value="modelValue[key]"
          :aria-invalid="!valid"
          @input="edit(key, $event)"
        />
      </label>
    </div>
  </div>
</template>

<style scoped>
.region-editor {
  text-align: center;
}
.reference {
  display: inline-block;
  position: relative;
  max-width: 100%;
  overflow: hidden;
  touch-action: none;
  cursor: crosshair;
  user-select: none;
}
.reference img {
  display: block;
  max-width: 100%;
  max-height: 42vh;
  pointer-events: none;
}
.reference span {
  position: absolute;
  box-sizing: border-box;
  overflow: hidden;
  border: 1px dashed white;
  text-align: left;
  pointer-events: none;
}
.reference b {
  display: inline-block;
  padding: 2px 5px;
  font-size: 12px;
  background: #303743;
  color: white;
}
.reference .selection {
  border: 2px solid #3474ff;
  box-shadow: 0 0 0 2000px rgb(0 0 0 / 40%);
}
.selection b {
  background: #175bdb;
}
.coordinates {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 8px;
  margin: 8px 0;
}
.coordinates label {
  display: grid;
  gap: 4px;
  text-align: start;
}
.coordinates input {
  box-sizing: border-box;
  width: 80px;
  border: 1px solid #bbbfc4;
  padding: 4px;
  border-radius: 4px;
}
.coordinates input[aria-invalid='true'] {
  border-color: #bf3030;
}
</style>
