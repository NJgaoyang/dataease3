<script setup lang="ts">
import { ref } from 'vue'
import { ElMessage } from 'element-plus-secondary'
import request from '@/config/axios'
type Value = { valueIds: string[]; value: string }
type OrgRow = { id: string; binding: Value }
type Org = { id: string; name: string; children?: Org[] }
const visible = ref(false)
const busy = ref(false)
const ready = ref(false)
const id = ref('')
const name = ref('')
const kind = ref('')
const globalEnabled = ref(false)
const globalValue = ref<Value>({ valueIds: [], value: '' })
const orgRows = ref<OrgRow[]>([])
const orgOptions = ref<{ id: string; name: string }[]>([])
const choices = ref<{ id: string; value: string }[]>([])
let seq = 0
const empty = (): Value => ({ valueIds: [], value: '' })
function normalize(v?: Partial<Value>): Value {
  return { valueIds: (v?.valueIds || []).map(String), value: v?.value || '' }
}
function flatten(nodes: Org[], prefix = ''): { id: string; name: string }[] {
  return nodes.flatMap(o => [
    { id: String(o.id), name: prefix + o.name },
    ...flatten(o.children || [], prefix + o.name + ' / ')
  ])
}
async function open(variableId: string, variableName: string, type: string) {
  const current = ++seq
  id.value = variableId
  name.value = variableName
  kind.value = type
  visible.value = true
  busy.value = true
  ready.value = false
  globalEnabled.value = false
  globalValue.value = empty()
  orgRows.value = []
  choices.value = []
  orgOptions.value = []
  try {
    const [scope, orgs, values] = await Promise.all([
      request.get<Promise<IResponse<{ global?: Value; organizations?: Record<string, Value> }>>>({
        url: '/sysVariable/scopes/' + encodeURIComponent(variableId)
      }),
      request.get<Promise<IResponse<Org[]>>>({ url: '/org/page/tree' }),
      type === 'text'
        ? request.get<Promise<IResponse<{ id: string; value: string }[]>>>({
            url: '/sysVariable/value/selected/' + encodeURIComponent(variableId)
          })
        : Promise.resolve({ data: [] })
    ])
    if (current !== seq) return
    globalEnabled.value = !!scope.data?.global
    globalValue.value = normalize(scope.data?.global)
    orgRows.value = Object.entries(scope.data?.organizations || {}).map(([id, v]) => ({
      id,
      binding: normalize(v as Value)
    }))
    orgOptions.value = flatten(orgs.data || [])
    choices.value = (values.data || []).map(v => ({ id: String(v.id), value: v.value }))
    ready.value = true
  } finally {
    if (current === seq) busy.value = false
  }
}
function add() {
  orgRows.value.push({ id: '', binding: empty() })
}
async function save() {
  if (!ready.value || busy.value) return
  const ids = orgRows.value.map(row => row.id)
  if (ids.some(id => !id) || new Set(ids).size !== ids.length) {
    ElMessage.warning('请选择不重复的组织')
    return
  }
  busy.value = true
  try {
    await request.post({
      url: '/sysVariable/scopes/' + encodeURIComponent(id.value),
      data: {
        global: globalEnabled.value ? globalValue.value : null,
        organizations: Object.fromEntries(orgRows.value.map(row => [row.id, row.binding]))
      }
    })
    ElMessage.success('作用域已保存')
    visible.value = false
  } finally {
    busy.value = false
  }
}
defineExpose({ open })
</script>
<template>
  <el-dialog
    v-model="visible"
    :title="'变量作用域 · ' + name"
    width="720px"
    :close-on-click-modal="false"
  >
    <div v-loading="busy">
      <el-alert
        type="info"
        :closable="false"
        title="优先级：用户显式赋值 > 当前组织覆盖值 > 全局默认值。失效值不会自动回退。"
      />
      <div class="scope-row">
        <el-checkbox v-model="globalEnabled">全局默认值</el-checkbox>
        <template v-if="globalEnabled">
          <el-select
            v-if="kind === 'text'"
            v-model="globalValue.valueIds"
            multiple
            filterable
            placeholder="选择变量值"
          >
            <el-option
              v-for="item in choices"
              :key="item.id"
              :label="item.value"
              :value="item.id"
            />
          </el-select>
          <el-input v-else v-model="globalValue.value" placeholder="输入变量值" />
        </template>
      </div>
      <h4>组织覆盖值</h4>
      <div v-for="(row, i) in orgRows" :key="i" class="scope-row">
        <el-select v-model="row.id" filterable placeholder="选择组织">
          <el-option v-for="org in orgOptions" :key="org.id" :label="org.name" :value="org.id" />
        </el-select>
        <el-select
          v-if="kind === 'text'"
          v-model="row.binding.valueIds"
          multiple
          filterable
          placeholder="选择变量值"
        >
          <el-option v-for="item in choices" :key="item.id" :label="item.value" :value="item.id" />
        </el-select>
        <el-input v-else v-model="row.binding.value" placeholder="输入变量值" />
        <el-button link type="danger" @click="orgRows.splice(i, 1)">删除</el-button>
      </div>
      <el-button :disabled="!ready || orgRows.length >= 100" @click="add">新增组织覆盖</el-button>
    </div>
    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :disabled="!ready" :loading="busy" @click="save">保存</el-button>
    </template>
  </el-dialog>
</template>
<style scoped>
.scope-row {
  display: flex;
  gap: 12px;
  align-items: center;
  margin: 14px 0;
}
.scope-row :deep(.el-select),
.scope-row :deep(.el-input) {
  flex: 1;
  min-width: 0;
}
</style>
