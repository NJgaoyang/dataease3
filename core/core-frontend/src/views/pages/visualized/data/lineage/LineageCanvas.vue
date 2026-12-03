<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, useId, watch } from 'vue'

type Node = { id: string; type: string; label: string; layer: number }
type Edge = { source: string; target: string; relation: string }

const props = defineProps<{
  nodes: Node[]
  edges: Edge[]
  labels: Record<string, string>
  focus: string
  active: Set<string>
}>()
const emit = defineEmits<{
  (event: 'select', id: string): void
}>()
const viewport = ref<HTMLElement>()
const canvas = ref<HTMLElement>()
const zoom = ref(1)
const arrowId = useId()
let autoFit = true
const expanded = ref(false)
const width = 184
const height = 52
const pitch = 244
const rowPitch = 72
const padding = 24
const headings = ['数据源', '表 / SQL', '数据集 / 字段', '图表', '仪表板 / 大屏']

const layout = computed(() => {
  const groups = headings.map((_, layer) => props.nodes.filter(node => node.layer === layer))
  const peak = Math.max(1, ...groups.map(group => group.length))
  const nodes = groups.flatMap((group, layer) => {
    const offset = Math.max(0, (Math.min(peak, 8) - Math.min(group.length, 8)) * rowPitch * 0.5)
    return group.map((node, index) => ({
      ...node,
      x: padding + layer * pitch,
      y: 64 + offset + index * rowPitch
    }))
  })
  const byId = new Map(nodes.map(node => [node.id, node]))
  const edges = props.edges.flatMap(edge => {
    const source = byId.get(edge.source)
    const target = byId.get(edge.target)
    if (!source || !target) return []
    const x1 = source.x + width
    const y1 = source.y + height / 2
    const y2 = target.y + height / 2
    let path: string
    if (source.layer === target.layer) {
      const outside = x1 + 22
      path = `M ${x1} ${y1} C ${outside} ${y1}, ${outside} ${y2}, ${x1} ${y2}`
    } else {
      const x2 = target.x
      const middle = (x1 + x2) / 2
      path = `M ${x1} ${y1} C ${middle} ${y1}, ${middle} ${y2}, ${x2} ${y2}`
    }
    return [{ ...edge, path }]
  })
  return {
    nodes,
    edges,
    groups,
    width: padding * 2 + pitch * (headings.length - 1) + width + 24,
    height: Math.max(420, ...nodes.map(node => node.y + height + padding))
  }
})
const zoomLabel = computed(() => Math.round(zoom.value * 100) + '%')
const fieldRelation = (relation: string) => relation.startsWith('FIELD_')
const muted = (id: string) => !!props.focus && !props.active.has(id)
const edgeActive = (edge: Edge) => !muted(edge.source) && !muted(edge.target)

function setZoom(value: number) {
  autoFit = false
  zoom.value = Math.max(0.35, Math.min(1.6, value))
}
async function fit() {
  autoFit = true
  await nextTick()
  if (!viewport.value) return
  zoom.value = Math.max(0.35, Math.min(1, viewport.value.clientWidth / layout.value.width))
  viewport.value.scrollTo({ left: 0, top: 0 })
}
async function toggleExpanded() {
  expanded.value = !expanded.value
  await fit()
  canvas.value?.focus()
}
function escape() {
  if (expanded.value) void toggleExpanded()
}
let observer: ResizeObserver | undefined
onMounted(() => {
  void fit()
  if (viewport.value) {
    observer = new ResizeObserver(() => {
      // Resize the fitted view without overriding a manually chosen zoom.
      if (autoFit) void fit()
    })
    observer.observe(viewport.value)
  }
})
onBeforeUnmount(() => observer?.disconnect())
watch(
  () => props.nodes,
  () => {
    void fit()
  }
)
</script>

<template>
  <section
    ref="canvas"
    class="lineage-canvas"
    :class="{ expanded }"
    tabindex="-1"
    @keydown.esc.stop="escape"
  >
    <div class="canvas-header">
      <div class="canvas-title">
        <strong>血缘图谱</strong>
        <span>共 {{ nodes.length }} 个节点 · {{ layout.edges.length }} 条关系</span>
      </div>
      <div class="canvas-actions">
        <el-button size="small" @click="fit">适应画布</el-button>
        <el-button-group>
          <el-button size="small" aria-label="缩小" @click="setZoom(zoom - 0.1)">−</el-button>
          <el-button size="small" @click="fit">{{ zoomLabel }}</el-button>
          <el-button size="small" aria-label="放大" @click="setZoom(zoom + 0.1)">+</el-button>
        </el-button-group>
        <el-button size="small" @click="toggleExpanded">
          {{ expanded ? '退出全屏' : '全屏' }}
        </el-button>
      </div>
    </div>
    <div ref="viewport" class="canvas-viewport">
      <div
        class="canvas-space"
        :style="{ width: layout.width * zoom + 'px', height: layout.height * zoom + 'px' }"
      >
        <div
          class="canvas-plane"
          :style="{
            width: layout.width + 'px',
            height: layout.height + 'px',
            transform: 'scale(' + zoom + ')'
          }"
        >
          <div
            v-for="(heading, i) in headings"
            :key="heading"
            class="layer-heading"
            :style="{ left: padding + i * pitch + 'px', width: width + 'px' }"
          >
            {{ heading }}（{{ layout.groups[i].length }}）
          </div>
          <svg class="connections" :width="layout.width" :height="layout.height" aria-hidden="true">
            <defs>
              <marker
                :id="arrowId"
                markerWidth="7"
                markerHeight="7"
                refX="6"
                refY="3"
                orient="auto"
              >
                <path d="M0 0L6 3L0 6Z" class="arrow-head" />
              </marker>
            </defs>
            <path
              v-for="edge in layout.edges"
              :key="edge.source + ':' + edge.target + ':' + edge.relation"
              :d="edge.path"
              :marker-end="'url(#' + arrowId + ')'"
              :class="{
                'edge-muted': !edgeActive(edge),
                'edge-field': fieldRelation(edge.relation)
              }"
            />
          </svg>
          <button
            v-for="node in layout.nodes"
            :key="node.id"
            type="button"
            class="graph-node"
            :class="{
              selected: node.id === focus,
              'dataset-node': node.type === 'DATASET',
              'node-muted': muted(node.id)
            }"
            :style="{
              left: node.x + 'px',
              top: node.y + 'px',
              width: width + 'px',
              height: height + 'px'
            }"
            :title="node.label"
            :aria-pressed="node.id === focus"
            @click="emit('select', node.id)"
          >
            <span class="node-symbol" aria-hidden="true">
              <svg v-if="node.type === 'DATASET' || node.type === 'DATASOURCE'" viewBox="0 0 24 24">
                <ellipse cx="12" cy="5.5" rx="8" ry="3.5" />
                <path d="M4 5.5v13c0 4.7 16 4.7 16 0v-13M4 12c0 4.7 16 4.7 16 0" />
              </svg>
              <svg v-else-if="node.layer < 3" viewBox="0 0 24 24">
                <rect x="3" y="4" width="18" height="16" rx="2" />
                <path d="M3 9h18M9 9v11M15 9v11M3 14h18" />
              </svg>
              <svg v-else viewBox="0 0 24 24">
                <rect x="3" y="4" width="18" height="16" rx="2" />
                <path d="M7 16v-4M12 16V8M17 16v-6" />
              </svg>
            </span>
            <span class="node-copy">
              <strong>{{ node.label }}</strong>
              <small>{{ labels[node.type] || node.type }}</small>
            </span>
          </button>
        </div>
      </div>
    </div>
    <div class="canvas-legend">
      <span><i class="legend-node"></i>数据源 / 表 / SQL / 数据集 / 图表 / 报表</span>
      <span><i class="legend-line"></i>数据依赖（箭头指向下游）</span>
      <span><i class="legend-line dashed"></i>字段依赖</span>
    </div>
  </section>
</template>

<style scoped lang="less">
.lineage-canvas {
  display: flex;
  min-width: 0;
  flex-direction: column;
  border: 1px solid #dee0e3;
  border-radius: 6px;
  background: var(--ContentBG, #fff);
  overflow: hidden;
  outline: none;
}
.canvas-header,
.canvas-legend {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  padding: 12px 16px;
}
.canvas-header {
  justify-content: space-between;
  border-bottom: 1px solid #eff0f1;
}
.canvas-title,
.canvas-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}
.canvas-title span,
.canvas-legend {
  font-size: 12px;
  color: #646a73;
}
.canvas-viewport {
  height: clamp(360px, 55vh, 680px);
  overflow: auto;
}
.canvas-space {
  position: relative;
  margin: 0 auto;
  overflow: hidden;
}
.canvas-plane {
  position: absolute;
  transform-origin: top left;
}
.layer-heading {
  position: absolute;
  top: 18px;
  border-radius: 4px;
  background: #f0f4ff;
  color: #3370ff;
  padding: 6px 0;
  font-size: 13px;
  text-align: center;
  font-weight: 500;
}
.connections {
  position: absolute;
  top: 0;
  left: 0;
  pointer-events: none;
}
.connections path {
  fill: none;
  stroke: #8da4ca;
  stroke-width: 1.4;
}
.connections .arrow-head {
  fill: #8da4ca;
  stroke: none;
}
.connections path.edge-field {
  stroke-dasharray: 4 4;
}
.connections path.edge-muted {
  opacity: 0.12;
}
.graph-node {
  position: absolute;
  display: flex;
  align-items: center;
  gap: 8px;
  text-align: left;
  border: 1px solid #dee0e3;
  border-radius: 6px;
  background: var(--ContentBG, #fff);
  color: #1f2329;
  padding: 8px;
  cursor: pointer;
  box-shadow: 0 2px 4px #1f23290a;
  &:hover,
  &:focus-visible {
    border-color: var(--ed-color-primary, #3370ff);
  }
}
.graph-node.dataset-node,
.graph-node.selected {
  border-color: var(--ed-color-primary, #3370ff);
  background: #edf3ff;
}
.graph-node.selected {
  box-shadow: 0 0 0 1px var(--ed-color-primary, #3370ff);
}
.graph-node.node-muted {
  opacity: 0.36;
}
.node-symbol {
  display: grid;
  place-items: center;
  flex: 0 0 28px;
  width: 28px;
  height: 28px;
  border-radius: 50%;
  background: #e8efff;
  color: var(--ed-color-primary, #3370ff);
}
.node-symbol svg {
  width: 18px;
  height: 18px;
  fill: none;
  stroke: currentColor;
  stroke-width: 1.7;
  stroke-linejoin: round;
}
.node-copy {
  display: flex;
  flex: 1;
  min-width: 0;
  flex-direction: column;
  gap: 4px;
}
.node-copy strong,
.node-copy small {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.node-copy strong {
  font-size: 13px;
  font-weight: 500;
}
.node-copy small {
  color: #646a73;
  font-size: 11px;
}
.canvas-legend {
  border-top: 1px solid #eff0f1;
}
.canvas-legend span {
  display: flex;
  align-items: center;
  gap: 6px;
}
.legend-node {
  width: 10px;
  height: 10px;
  border-radius: 2px;
  border: 1px solid #3370ff;
  background: #e8efff;
}
.legend-line {
  width: 20px;
  border-top: 1px solid #8da4ca;
}
.legend-line.dashed {
  border-top-style: dashed;
}
.lineage-canvas.expanded {
  position: fixed;
  inset: 16px;
  z-index: 2000;
  box-shadow: 0 0 0 100vmax #0006;
  .canvas-viewport {
    flex: 1;
    height: auto;
    min-height: 0;
  }
}
</style>
