<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessageBox } from 'element-plus-secondary'
import { captureAuthScope } from '@/utils/authSessionScope'
import { policyRuntimeBlocked } from '@/config/axios/policyRuntime'
import {
  clearAiKnowledge,
  getAiKnowledge,
  getAiSkillCatalogue,
  rememberAiReport,
  removeAiKnowledge,
  restoreAiSkill,
  saveAiKnowledge,
  type AiKnowledgeEntry,
  type AiKnowledgeKind,
  type AiKnowledgeProfile,
  type AiKnowledgeProposal,
  type AiReportSkillCatalogue
} from '@/api/aiKnowledge'

const props = defineProps<{
  datasetId: string
  enabled: boolean
  selectedSkillId: string
  disabled: boolean
  proposal?: AiKnowledgeProposal
}>()
const emit = defineEmits<{
  (e: 'update:enabled', value: boolean): void
  (e: 'update:selectedSkillId', value: string): void
  (e: 'changed'): void
  (e: 'working', value: boolean): void
}>()
const opened = ref(false)
const loading = ref(false)
const profile = ref<AiKnowledgeProfile>()
const catalogue = ref<AiReportSkillCatalogue>()
const failure = ref('')
const editing = ref<AiKnowledgeEntry>()
const formVisible = ref(false)
const title = ref('')
const content = ref('')
const kind = ref<AiKnowledgeKind>('BUSINESS_RULE')
const keywordText = ref('')
const scoped = ref(false)
const formEnabled = ref(true)
const stages = ref<string[]>(['layout', 'filters'])
const auth = captureAuthScope()
let epoch = 0
let reader: AbortController | undefined
const availableRecipes = computed(() =>
  profile.value?.entries.filter(entry => entry.kind === 'RECIPE' && entry.enabled) ?? []
)
const allowed = (value: number) => value === epoch && auth() && !policyRuntimeBlocked()
const resetForm = () => {
  editing.value = undefined
  title.value = ''
  content.value = ''
  kind.value = 'BUSINESS_RULE'
  keywordText.value = ''
  scoped.value = !!props.datasetId
  formEnabled.value = true
  stages.value = ['layout', 'filters']
  formVisible.value = false
}
const retire = () => {
  epoch++
  reader?.abort()
  reader = undefined
  profile.value = undefined
  catalogue.value = undefined
  loading.value = false
  emit('working', false)
  resetForm()
  failure.value = ''
}
const load = async () => {
  retire()
  if (!opened.value || !auth() || policyRuntimeBlocked()) return
  const id = props.datasetId
  const current = epoch
  reader = new AbortController()
  const signal = reader.signal
  loading.value = true
  emit('working', true)
  try {
    const [result, skills] = await Promise.all([
      getAiKnowledge(id, signal),
      getAiSkillCatalogue(signal)
    ])
    if (!allowed(current) || signal.aborted || id !== props.datasetId) return
    profile.value = result
    catalogue.value = skills
    if (props.selectedSkillId && !availableRecipes.value.some(skill => skill.id === props.selectedSkillId))
      emit('update:selectedSkillId', '')
  } catch {
    if (allowed(current) && !signal.aborted) failure.value = '无法读取业务记忆，请检查权限并重试。'
  } finally {
    if (allowed(current)) {
      loading.value = false
      emit('working', false)
    }
  }
}
watch(() => props.datasetId, () => void load(), { flush: 'sync' })
onBeforeUnmount(retire)
const toggle = () => {
  if (props.disabled || loading.value) return
  opened.value = !opened.value
  if (opened.value) void load()
  else retire()
}
const begin = (entry?: AiKnowledgeEntry) => {
  if (!profile.value || props.disabled || loading.value) return
  resetForm()
  editing.value = entry
  if (entry) {
    title.value = entry.title
    content.value = entry.content
    kind.value = entry.kind
    keywordText.value = entry.keywords.join('，')
    scoped.value = !!entry.datasetId
    formEnabled.value = entry.enabled
    stages.value = [...entry.stages]
  }
  formVisible.value = true
}
const mutate = async (operation: (revision: number, signal: AbortSignal) => Promise<AiKnowledgeProfile>) => {
  if (!profile.value || props.disabled || loading.value || !auth() || policyRuntimeBlocked()) return
  const current = epoch
  const id = props.datasetId
  reader?.abort()
  reader = new AbortController()
  const signal = reader.signal
  loading.value = true
  emit('working', true)
  failure.value = ''
  try {
    const result = await operation(profile.value.revision, signal)
    if (!allowed(current) || signal.aborted || id !== props.datasetId) return
    profile.value = result
    if (props.selectedSkillId && !availableRecipes.value.some(skill => skill.id === props.selectedSkillId))
      emit('update:selectedSkillId', '')
    resetForm()
    emit('changed')
  } catch {
    if (allowed(current) && !signal.aborted)
      failure.value = '保存未确认或版本已变化，请重新读取后再操作。'
  } finally {
    if (allowed(current)) {
      loading.value = false
      emit('working', false)
    }
  }
}
const save = () => {
  if (!title.value.trim() || !content.value.trim() || (scoped.value && !props.datasetId)) return
  const keywords = [...new Set(keywordText.value.split(/[,，、]/).map(item => item.trim()).filter(Boolean))]
  if (keywords.length > 8 || keywords.some(item => item.length < 2 || item.length > 32)) {
    failure.value = '关键词最多8个，每个2至32字。'
    return
  }
  const id = props.datasetId
  const value = {
    id: editing.value?.id,
    kind: kind.value,
    title: title.value.trim(),
    content: content.value.trim(),
    datasetId: scoped.value ? id : null,
    keywords,
    stages: kind.value === 'RECIPE' ? [...stages.value] : [],
    enabled: formEnabled.value
  }
  void mutate((expectedRevision, signal) => saveAiKnowledge(id, { ...value, expectedRevision }, signal))
}
const forget = async (entry: AiKnowledgeEntry) => {
  const current = epoch
  try {
    await ElMessageBox.confirm('删除该记忆或自定义 Skill？以后不会再用于新对话。', '确认删除', { type: 'warning' })
  } catch { return }
  if (!allowed(current)) return
  const id = props.datasetId
  await mutate((revision, signal) => removeAiKnowledge(id, entry.id, revision, signal))
}
const restore = async (entry: AiKnowledgeEntry) => {
  const current = epoch
  try {
    await ElMessageBox.confirm('将该历史版本恢复为一个新的 Skill 版本？', '恢复 Skill', { type: 'warning' })
  } catch { return }
  if (!allowed(current)) return
  const id = props.datasetId
  await mutate((revision, signal) => restoreAiSkill(id, entry.id, entry.version, revision, signal))
}
const forgetAll = async () => {
  const current = epoch
  try {
    await ElMessageBox.confirm('清除当前账号在本组织的全部长期业务记忆和自定义 Skills？包括其他数据集的私有条目。已保存报表及审计不受影响。', '确认清除全部', { type: 'warning' })
  } catch { return }
  if (!allowed(current)) return
  await mutate(clearAiKnowledge)
}
const remember = async () => {
  const proposal = props.proposal
  const current = epoch
  if (!proposal) return
  try {
    await ElMessageBox.confirm('将当前已验证方案的图表类型、布局和配色保存为当前数据集的报表偏好？不保存字段ID、公式、筛选值或查询结果。若当前会话已使用长期记忆，请先保存所需草稿，因为修改记忆会使旧会话失效。', '记住报表偏好', { type: 'info' })
  } catch { return }
  if (!allowed(current) || props.proposal !== proposal) return
  await mutate((revision, signal) => rememberAiReport(proposal, revision, '常用报表布局', signal))
}
</script>

<template>
  <section class="knowledge-panel">
    <div class="knowledge-heading">
      <strong>Skills 与业务记忆</strong>
      <el-button text size="small" :disabled="disabled || loading" @click="toggle">
        {{ opened ? '收起' : '管理' }}
      </el-button>
    </div>
    <el-checkbox
      :model-value="props.enabled"
      :disabled="disabled || loading"
      @change="value => emit('update:enabled', !!value)"
    >本轮使用长期业务记忆</el-checkbox>
    <p class="knowledge-hint">启用后，匹配的业务知识会发送给当前配置的 AI 模型。不要保存密码、客户明细等敏感数据；删除记忆不会删除已经发送给模型或记录在审计中的内容。</p>
    <div v-if="opened" class="knowledge-body">
      <p v-if="loading" class="knowledge-hint">正在读取或保存…</p>
      <p v-if="failure" role="alert" class="knowledge-error">{{ failure }}</p>
      <el-button size="small" :disabled="disabled || loading" @click="load">重新读取</el-button>
      <template v-if="profile">
        <el-select
          :model-value="selectedSkillId"
          placeholder="自动匹配 Skill（需启用记忆）"
          clearable
          filterable
          :disabled="disabled || loading || !datasetId"
          @change="value => emit('update:selectedSkillId', String(value || ''))"
        >
          <el-option
            v-for="recipe in availableRecipes"
            :key="recipe.id"
            :label="recipe.title + ' · v' + recipe.version"
            :value="recipe.id"
          />
        </el-select>
        <p class="knowledge-hint">显式选择 Skill 也会发送该 Skill 的业务描述，不会扩大权限。</p>
        <div class="knowledge-actions">
          <el-button size="small" :disabled="disabled || loading" @click="begin()">新增</el-button>
          <el-button v-if="proposal" size="small" :disabled="disabled || loading" @click="remember">记住当前报表布局</el-button>
          <el-button size="small" text :disabled="disabled || loading" @click="forgetAll">清除全部</el-button>
        </div>
        <div v-for="entry in profile.entries" :key="entry.id" class="knowledge-entry">
          <strong>{{ entry.title }}</strong>
          <span class="knowledge-hint">{{ entry.kind === 'RECIPE' ? 'Skill' : entry.kind === 'PREFERENCE' ? '报表偏好' : '业务规则' }} · {{ entry.datasetId ? '当前数据集' : '通用' }} · v{{ entry.version }} · {{ entry.enabled ? '已启用' : '已停用' }}</span>
          <span class="knowledge-content">{{ entry.content }}</span>
          <div>
            <el-button text size="small" :disabled="disabled || loading" @click="begin(entry)">编辑</el-button>
            <el-button text size="small" :disabled="disabled || loading" @click="forget(entry)">删除</el-button>
          </div>
        </div>
        <details v-if="profile.versions.length">
          <summary>Skills 历史版本（最多保留24个）</summary>
          <div v-for="version in profile.versions" :key="version.id + ':' + version.version" class="knowledge-entry">
            <strong>{{ version.title }} · v{{ version.version }}</strong>
            <span class="knowledge-content">{{ version.content }}</span>
            <el-button size="small" text :disabled="disabled || loading" @click="restore(version)">恢复为新版本</el-button>
          </div>
        </details>
        <p v-if="!profile.entries.length" class="knowledge-hint">暂无当前数据集可用的记忆，可添加业务口径或报表偏好。</p>
        <div v-if="formVisible" class="knowledge-form">
          <el-select v-model="kind" :disabled="!!editing || disabled || loading">
            <el-option label="业务规则" value="BUSINESS_RULE" />
            <el-option label="报表偏好" value="PREFERENCE" />
            <el-option label="自定义 Skill" value="RECIPE" />
          </el-select>
          <el-input v-model="title" maxlength="80" placeholder="名称，如：设备出租率口径" :disabled="disabled || loading" />
          <el-input v-model="content" type="textarea" :rows="4" maxlength="1000" placeholder="描述业务规则、统计口径、偏好或 Skill 的处理要求" :disabled="disabled || loading" />
          <el-input v-model="keywordText" maxlength="260" placeholder="匹配关键词（逗号分隔，可选）" :disabled="disabled || loading" />
          <el-checkbox v-model="scoped" :disabled="!!editing || !datasetId || disabled || loading">仅限当前数据集</el-checkbox>
          <el-checkbox v-model="formEnabled" :disabled="disabled || loading">启用</el-checkbox>
          <template v-if="kind === 'RECIPE'">
            <el-select v-model="stages" multiple placeholder="选择工作流阶段" :disabled="disabled || loading">
              <el-option v-for="stage in catalogue?.stages" :key="stage.id" :label="stage.title" :value="stage.id" />
            </el-select>
            <p class="knowledge-hint">字段映射、方案校验、授权预览和显式草稿创建始终保留。</p>
          </template>
          <div class="knowledge-actions">
            <el-button size="small" type="primary" :disabled="disabled || loading || !title.trim() || !content.trim() || (kind === 'RECIPE' && !stages.length)" @click="save">保存</el-button>
            <el-button size="small" :disabled="loading" @click="resetForm">取消</el-button>
          </div>
        </div>
      </template>
      <details v-if="catalogue">
        <summary>内置原生 Skills</summary>
        <div v-for="skill in catalogue.nativeSkills" :key="skill.id" class="knowledge-entry">
          <strong>{{ skill.name }}</strong>
          <span class="knowledge-hint">版本 {{ skill.version }} · {{ skill.retrySafety }}</span>
        </div>
        <div v-for="stage in catalogue.stages" :key="stage.id" class="knowledge-hint">{{ stage.title }} · {{ stage.execution }}</div>
      </details>
    </div>
  </section>
</template>

<style scoped>
.knowledge-panel, .knowledge-body, .knowledge-form { display: grid; gap: 8px; }
.knowledge-heading, .knowledge-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; }
.knowledge-heading { justify-content: space-between; }
.knowledge-entry { display: grid; gap: 3px; padding: 8px; border: 1px solid #dee0e3; border-radius: 6px; }
.knowledge-hint { font-size: 12px; line-height: 1.5; color: #646a73; overflow-wrap: anywhere; }
.knowledge-content { font-size: 12px; white-space: pre-wrap; overflow-wrap: anywhere; max-height: 100px; overflow: auto; }
.knowledge-error { color: #d54941; font-size: 12px; }
</style>
