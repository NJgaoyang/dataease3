<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus-secondary'
import { useI18n } from '@/hooks/web/useI18n'
import { captureAuthScope } from '@/utils/authSessionScope'
import {
  metricAlerts as api,
  periods,
  conditions,
  type AlertRule,
  type AlertSpec,
  type Feedback,
  type Overview,
  type AlertOption,
  type AlertFields
} from '@/api/metricAlert'

const { t } = useI18n()
const label = (key: string) => t('metric_alert.' + key)
const route = useRoute()
const overview = ref<Overview>({ channels: [], rules: [], runs: [], zone: '' })
const busy = ref(false)
const tab = ref('rules')
const channelRows = computed(() => {
  const linked = new Map<string, AlertRule[]>()
  for (const rule of overview.value.rules) {
    const id = rule.spec.channelId
    const rules = linked.get(id)
    if (rules) rules.push(rule)
    else linked.set(id, [rule])
  }
  return overview.value.channels.map(channel => ({
    ...channel,
    rules: linked.get(channel.id) ?? []
  }))
})
const history = computed(() =>
  overview.value.runs.filter(
    r => tab.value === 'logs' || ['TRIGGERED', 'RECOVERED', 'SEND_FAILED'].includes(r.outcome)
  )
)
const dashboards = ref<AlertOption[]>([])
const dashboard = ref('')
const charts = ref<AlertOption[]>([])
const fields = ref<AlertFields>()
const editing = ref(false)
const channelOpen = ref(false)
const editingId = ref('')
const blankChannel = () => ({ name: '', webhook: '', secret: '' })
const channel = ref(blankChannel())
const preview = ref<Feedback>()
const previewPanel = ref<HTMLElement>()
const blank = (): AlertSpec => ({
  name: '',
  chartId: '',
  dateId: '',
  metricId: '',
  groupId: '',
  channelId: '',
  period: 'YESTERDAY',
  condition: 'BELOW',
  time: '09:00',
  threshold: 0,
  consecutive: 1,
  recovery: true
})
const form = ref<AlertSpec>(blank())
const relative = computed(() => ['RISE', 'FALL'].includes(form.value.condition))
const valid = computed(() => {
  const f = form.value
  return (
    fields.value &&
    f.name.trim() &&
    f.time &&
    overview.value.channels.some(c => c.id === f.channelId) &&
    fields.value.metrics.some(m => m.id === f.metricId) &&
    (!f.groupId || fields.value.groups.some(g => g.id === f.groupId)) &&
    (f.period === 'ALL' || fields.value.dates.some(d => d.id === f.dateId)) &&
    (f.condition === 'EMPTY' ||
      (Number.isFinite(f.threshold) && (!relative.value || f.threshold >= 0))) &&
    Number.isInteger(f.consecutive) &&
    f.consecutive >= 1 &&
    f.consecutive <= 7
  )
})
const current = captureAuthScope()
let seq = 0
async function refresh() {
  const result = await api.overview()
  if (current()) overview.value = result
}
async function work(action: () => Promise<void>) {
  if (busy.value || !current()) return
  busy.value = true
  try {
    await action()
  } finally {
    busy.value = false
  }
}
async function selectDashboard() {
  const token = ++seq
  fields.value = undefined
  charts.value = []
  Object.assign(form.value, { chartId: '', metricId: '', groupId: '', dateId: '' })
  const result = await api.charts(dashboard.value)
  if (token === seq && current()) charts.value = result
}
async function selectChart() {
  const token = ++seq
  fields.value = undefined
  Object.assign(form.value, { metricId: '', groupId: '', dateId: '' })
  const result = await api.fields(form.value.chartId)
  if (token !== seq || !current()) return
  fields.value = result
  form.value.metricId = result.metrics[0]?.id || ''
  form.value.dateId = result.dates[0]?.id || ''
}
async function openRule(rule?: AlertRule, chartId = '') {
  const token = ++seq
  editingId.value = rule?.id || ''
  form.value = rule
    ? { ...rule.spec }
    : { ...blank(), chartId, channelId: overview.value.channels[0]?.id || '' }
  dashboard.value = ''
  fields.value = undefined
  charts.value = []
  preview.value = undefined
  if (!dashboards.value.length) dashboards.value = await api.dashboards()
  if (!current() || token !== seq) return
  editing.value = true
  if (form.value.chartId) {
    const result = await api.fields(form.value.chartId)
    if (!current() || token !== seq) return
    fields.value = result
    dashboard.value = result.dashboardId
    if (!rule) {
      form.value.metricId = result.metrics[0]?.id || ''
      form.value.dateId = result.dates[0]?.id || ''
    }
    const list = await api.charts(result.dashboardId)
    if (current() && token === seq) charts.value = list
  }
}
watch(
  form,
  () => {
    preview.value = undefined
  },
  { deep: true }
)
function normalize() {
  const f = form.value
  if (f.period === 'ALL') {
    f.consecutive = 1
    f.dateId = ''
  }
  if (f.condition === 'EMPTY') {
    f.groupId = ''
    f.threshold = 0
  }
  if ((relative.value && f.period === 'ALL') || (!relative.value && f.period === 'LAST_WEEKDAY'))
    f.period = 'YESTERDAY'
}
function save() {
  return work(async () => {
    await api.save(form.value, editingId.value)
    editing.value = false
    ElMessage.success(label('saved'))
    await refresh()
  })
}
function checkRule() {
  return work(async () => {
    const spec = JSON.stringify(form.value)
    const result = await api.preview(form.value)
    if (!current() || !editing.value || spec !== JSON.stringify(form.value)) return
    preview.value = result
    await nextTick()
    previewPanel.value?.scrollIntoView({ block: 'nearest' })
  })
}
function addChannel() {
  return work(async () => {
    await api.addChannel(channel.value)
    channelOpen.value = false
    await refresh()
    if (editing.value) form.value.channelId = overview.value.channels[0]?.id || ''
  })
}
function testChannel(id: string) {
  return work(async () => {
    const result = await api.testChannel(id)
    if (result.outcome === 'SENT') ElMessage.success(result.detail)
    else ElMessage.error(result.detail)
  })
}
function toggle(rule: AlertRule) {
  return work(async () => {
    await api.toggle(rule.id, !rule.enabled)
    await refresh()
  })
}
async function remove(id: string, name: string, robot = false) {
  const ok = await ElMessageBox.confirm(label('confirm') + '「' + name + '」？', label('remove'), {
    type: 'warning'
  }).then(
    () => true,
    () => false
  )
  if (ok)
    await work(async () => {
      if (robot) await api.removeChannel(id)
      else await api.removeRule(id)
      await refresh()
    })
}
function time(value: number) {
  return new Date(value).toLocaleString(undefined, {
    timeZone: overview.value.zone || undefined,
    hour12: false
  })
}
onMounted(() =>
  work(async () => {
    await refresh()
    const chart = route.query.chartId
    if (typeof chart === 'string' && /^\d+$/.test(chart)) await openRule(undefined, chart)
  })
)
</script>
<template>
  <main class="metric-page">
    <div class="heading">
      <div>
        <h2>{{ label('title') }}</h2>
        <small>{{ label('scope') }} · {{ overview.zone }}</small>
      </div>
      <div>
        <el-button :loading="busy" @click="work(refresh)">{{ label('refresh') }}</el-button>
        <el-button v-if="tab === 'channels'" type="primary" @click="channelOpen = true">{{
          label('addChannel')
        }}</el-button>
        <el-button v-else type="primary" :disabled="busy" @click="work(() => openRule())">{{
          label('add')
        }}</el-button>
      </div>
    </div>
    <el-tabs v-model="tab">
      <el-tab-pane
        v-for="key in ['rules', 'records', 'channels', 'logs']"
        :key="key"
        :label="label(key)"
        :name="key"
      />
    </el-tabs>
    <el-table v-if="tab === 'rules'" :data="overview.rules" :empty-text="label('noRules')">
      <el-table-column prop="spec.name" :label="label('name')" min-width="150" />
      <el-table-column :label="label('condition')" min-width="210">
        <template #default="{ row }"
          >{{ label(row.spec.period) }} · {{ label(row.spec.condition) }}
          <template v-if="row.spec.condition !== 'EMPTY'"
            >{{ row.spec.threshold
            }}{{ ['RISE', 'FALL'].includes(row.spec.condition) ? '%' : '' }}</template
          >
        </template>
      </el-table-column>
      <el-table-column :label="label('next')" min-width="176"
        ><template #default="{ row }">{{
          row.enabled ? time(row.nextAt) : '—'
        }}</template></el-table-column
      >
      <el-table-column :label="label('status')" width="115"
        ><template #default="{ row }">
          <el-tag :type="!row.enabled ? 'info' : row.firing ? 'danger' : 'success'">{{
            label(!row.enabled ? 'paused' : row.firing ? 'firing' : 'enabled')
          }}</el-tag>
        </template></el-table-column
      >
      <el-table-column :label="label('actions')" width="230"
        ><template #default="{ row }">
          <div class="rule-actions">
            <el-button link type="primary" :disabled="busy" @click="work(() => openRule(row))">{{
              label('edit')
            }}</el-button>
            <el-button link type="primary" :disabled="busy" @click="toggle(row)">{{
              label(row.enabled ? 'pause' : 'resume')
            }}</el-button>
            <el-button link type="danger" :disabled="busy" @click="remove(row.id, row.spec.name)">{{
              label('remove')
            }}</el-button>
          </div>
        </template></el-table-column
      >
    </el-table>
    <el-table v-else-if="tab === 'channels'" :data="channelRows" :empty-text="label('noChannels')">
      <el-table-column prop="name" :label="label('robot')" />
      <el-table-column :label="label('sign')"
        ><template #default="{ row }">{{
          label(row.signed ? 'signed' : 'unsigned')
        }}</template></el-table-column
      >
      <el-table-column :label="label('linkedRules')" min-width="240">
        <template #default="{ row }">
          <template v-if="row.rules.length">
            <div class="linked-rules">
              <el-button
                v-for="rule in row.rules"
                :key="rule.id"
                link
                type="primary"
                :disabled="busy"
                @click="work(() => openRule(rule))"
              >
                {{ rule.spec.name }}{{ rule.enabled ? '' : ' (' + label('paused') + ')' }}
              </el-button>
            </div>
            <small>{{ label('channelInUse') }}</small>
          </template>
          <span v-else>—</span>
        </template>
      </el-table-column>
      <el-table-column :label="label('actions')" min-width="205"
        ><template #default="{ row }">
          <el-button type="primary" link :disabled="busy" @click="testChannel(row.id)">{{
            label('send')
          }}</el-button>
          <el-button
            type="danger"
            link
            :disabled="busy || row.rules.length > 0"
            @click="remove(row.id, row.name, true)"
            >{{ label('remove') }}</el-button
          >
        </template></el-table-column
      >
    </el-table>
    <template v-else>
      <small>{{ label('retention') }}</small>
      <el-table :data="history">
        <el-table-column :label="label('executed')" width="210"
          ><template #default="{ row }">{{ time(row.executedAt) }}</template></el-table-column
        >
        <el-table-column prop="name" :label="label('name')" min-width="145" />
        <el-table-column :label="label('status')" width="145"
          ><template #default="{ row }"
            ><el-tag
              :type="
                ['ERROR', 'SEND_FAILED', 'TRIGGERED'].includes(row.outcome) ? 'danger' : 'info'
              "
              >{{ label(row.outcome) }}</el-tag
            ></template
          ></el-table-column
        >
        <el-table-column :label="label('detail')" min-width="330"
          ><template #default="{ row }"
            ><div class="detail">{{ row.detail }}</div></template
          ></el-table-column
        >
      </el-table>
    </template>
    <el-dialog
      v-model="editing"
      class="metric-rule-dialog"
      :title="label(editingId ? 'edit' : 'add')"
      width="min(720px, calc(100vw - 32px))"
      align-center
      append-to-body
      :close-on-click-modal="false"
      destroy-on-close
    >
      <el-form class="metric-form" label-position="top" :disabled="busy">
        <el-form-item :label="label('name')" required
          ><el-input v-model="form.name" maxlength="80"
        /></el-form-item>
        <div class="pair">
          <el-form-item :label="label('dashboard')" required
            ><el-select v-model="dashboard" filterable @change="selectDashboard">
              <el-option
                v-for="item in dashboards"
                :key="item.id"
                :value="item.id"
                :label="item.label"
              /> </el-select
          ></el-form-item>
          <el-form-item :label="label('chart')" required
            ><el-select v-model="form.chartId" filterable @change="selectChart">
              <el-option
                v-for="item in charts"
                :title="item.label"
                :key="item.id"
                :value="item.id"
                :label="item.label"
              /> </el-select
          ></el-form-item>
        </div>
        <div class="pair">
          <el-form-item :label="label('metric')" required
            ><el-select v-model="form.metricId" filterable>
              <el-option
                v-for="item in fields?.metrics"
                :key="item.id"
                :value="item.id"
                :label="item.label"
              /> </el-select
          ></el-form-item>
          <el-form-item :label="label('group')"
            ><el-select
              v-model="form.groupId"
              clearable
              :placeholder="label('total')"
              :disabled="form.condition === 'EMPTY'"
            >
              <el-option
                v-for="item in fields?.groups"
                :key="item.id"
                :value="item.id"
                :label="item.label"
              /> </el-select
          ></el-form-item>
        </div>
        <small>{{ label(fields && !fields.metrics.length ? 'unsupported' : 'filterNote') }}</small>
        <div class="pair">
          <el-form-item :label="label('condition')"
            ><el-select v-model="form.condition" @change="normalize">
              <el-option
                v-for="item in conditions"
                :key="item"
                :value="item"
                :label="label(item)"
              /> </el-select
          ></el-form-item>
          <el-form-item
            v-if="form.condition !== 'EMPTY'"
            :label="label('threshold') + (relative ? ' (%)' : '')"
          >
            <el-input-number v-model="form.threshold" :controls="false" />
          </el-form-item>
        </div>
        <div class="pair">
          <el-form-item :label="label('period')"
            ><el-select v-model="form.period" @change="normalize">
              <el-option
                v-for="item in periods"
                :key="item"
                :value="item"
                :label="label(item)"
                :disabled="(item === 'LAST_WEEKDAY' && !relative) || (item === 'ALL' && relative)"
              /> </el-select
          ></el-form-item>
          <el-form-item v-if="form.period !== 'ALL'" :label="label('date')" required
            ><el-select v-model="form.dateId" filterable>
              <el-option
                v-for="item in fields?.dates"
                :key="item.id"
                :value="item.id"
                :label="item.label"
              /> </el-select
          ></el-form-item>
        </div>
        <small v-if="relative">{{
          label(form.period === 'LAST_WEEKDAY' ? 'sameDay' : 'baseline')
        }}</small>
        <div class="pair">
          <el-form-item :label="label('count')"
            ><el-input-number
              v-model="form.consecutive"
              :disabled="form.period === 'ALL'"
              :min="1"
              :max="7"
              :precision="0"
          /></el-form-item>
          <el-form-item :label="label('daily') + ' · ' + overview.zone"
            ><input v-model="form.time" class="clock" type="time" :disabled="busy"
          /></el-form-item>
        </div>
        <el-form-item :label="label('robot')" required>
          <el-select v-model="form.channelId" style="width: 70%">
            <el-option
              v-for="item in overview.channels"
              :key="item.id"
              :value="item.id"
              :label="item.name"
            />
          </el-select>
          <el-button link type="primary" @click="channelOpen = true">{{
            label('addChannel')
          }}</el-button>
        </el-form-item>
        <el-checkbox v-model="form.recovery">{{ label('recovery') }}</el-checkbox>
        <div v-if="preview" ref="previewPanel" class="detail sample">
          <b>{{ label(preview.outcome) }}</b
          ><br />{{ preview.detail }}
        </div>
      </el-form>
      <template #footer>
        <el-button @click="editing = false">{{ label('cancel') }}</el-button>
        <el-button :disabled="!valid || busy" @click="checkRule">{{ label('test') }}</el-button>
        <el-button type="primary" :disabled="!valid" :loading="busy" @click="save">{{
          label('save')
        }}</el-button>
      </template>
    </el-dialog>
    <el-dialog
      v-model="channelOpen"
      append-to-body
      width="480px"
      :title="label('addChannel')"
      @closed="channel = blankChannel()"
    >
      <el-form label-position="top">
        <el-form-item :label="label('robot')" required
          ><el-input v-model="channel.name" maxlength="80"
        /></el-form-item>
        <el-form-item label="Webhook" required
          ><el-input
            v-model.trim="channel.webhook"
            type="password"
            autocomplete="new-password"
            placeholder="https://oapi.dingtalk.com/robot/send?access_token=…"
        /></el-form-item>
        <el-form-item :label="label('secret')"
          ><el-input
            v-model.trim="channel.secret"
            type="password"
            autocomplete="new-password"
            placeholder="SEC…"
        /></el-form-item>
        <small>{{ label('secretNote') }}</small>
      </el-form>
      <template #footer>
        <el-button @click="channelOpen = false">{{ label('cancel') }}</el-button>
        <el-button
          type="primary"
          :loading="busy"
          :disabled="!channel.name.trim() || !channel.webhook"
          @click="addChannel"
          >{{ label('save') }}</el-button
        >
      </template>
    </el-dialog>
  </main>
</template>
<style lang="less">
.ed-dialog.metric-rule-dialog {
  display: flex;
  flex-direction: column;
  max-height: calc(100vh - 32px);

  .ed-dialog__body {
    min-height: 0;
    overflow-y: auto;
    overscroll-behavior: contain;
  }

  .ed-dialog__header,
  .ed-dialog__footer {
    flex: none;
  }
}
</style>
<style scoped lang="less">
.metric-page {
  height: 100%;
  overflow: auto;
  padding: 24px 32px;
  background: var(--ed-bg-color, #fff);
}
.heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 16px;
  h2 {
    margin: 0 0 4px;
    font-size: 20px;
  }
}
.linked-rules {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 12px;

  :deep(.ed-button) {
    margin: 0;
    padding: 0;
    min-width: 0;
    white-space: normal;
    overflow-wrap: anywhere;
    text-align: left;
  }
}
.rule-actions {
  display: flex;
  align-items: center;
  gap: 16px;
  white-space: nowrap;

  :deep(.ed-button) {
    flex: none;
    width: auto;
    min-width: 0;
    margin: 0;
    padding: 0;
  }
}
.pair {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;

  @media (max-width: 600px) {
    grid-template-columns: minmax(0, 1fr);
    gap: 0;
  }
}
.metric-form :deep(.ed-select),
.metric-form :deep(.ed-input-number),
.clock {
  width: 100%;
}
.clock {
  border: 1px solid var(--ed-border-color, #d5dae3);
  border-radius: 5px;
  padding: 5px 10px;
  color: inherit;
  background: transparent;
}
small {
  display: block;
  color: var(--ed-text-color-secondary, #646e80);
  line-height: 1.6;
}
.metric-form small {
  margin-bottom: 14px;
}
.detail {
  white-space: pre-line;
  overflow-wrap: anywhere;
}
.sample {
  background: var(--ed-fill-color-light, #f2f6ff);
  border-radius: 8px;
  padding: 14px;
  margin-top: 12px;
  line-height: 1.7;
}
</style>
