<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useKnowledgeI18n } from './AiKnowledgeI18n'
import { ElMessageBox } from 'element-plus-secondary'
import { captureAuthScope } from '@/utils/authSessionScope'
import { policyRuntimeBlocked } from '@/config/axios/policyRuntime'
import {
  clearAiKnowledge,
  getAiKnowledge,
  getAiMetricDictionary,
  getAiSkillCatalogue,
  publishAiMetric,
  rememberAiReport,
  removeAiKnowledge,
  restoreAiSkill,
  saveAiKnowledge,
  subscribeAiMetricDictionary,
  unpublishAiMetric,
  type AiKnowledgeEntry,
  type AiKnowledgeKind,
  type AiKnowledgeProfile,
  type AiKnowledgeProposal,
  type AiMetricDictionary,
  type AiReportSkillCatalogue
} from '@/api/aiKnowledge'
import AiKnowledgeForget from './AiKnowledgeForget.vue'

const { t: tr } = useKnowledgeI18n()

const props = defineProps<{
  datasetId: string
  enabled: boolean
  selectedSkillId: string
  disabled: boolean
  proposal?: AiKnowledgeProposal
  correction?: string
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
const dictionary = ref<AiMetricDictionary>()
const shared = ref(false)
const grain = ref('')
const unit = ref('')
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
const availableRecipes = computed(
  () => profile.value?.entries.filter(entry => entry.kind === 'RECIPE' && entry.enabled) ?? []
)
const allowed = (value: number) => value === epoch && auth() && !policyRuntimeBlocked()
const resetForm = () => {
  editing.value = undefined
  shared.value = false
  grain.value = ''
  unit.value = ''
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
  dictionary.value = undefined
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
    const [result, skills, glossary] = await Promise.all([
      getAiKnowledge(id, signal),
      getAiSkillCatalogue(signal),
      id ? getAiMetricDictionary(id, signal).catch(() => undefined) : undefined
    ])
    if (!allowed(current) || signal.aborted || id !== props.datasetId) return
    profile.value = result
    dictionary.value = glossary
    catalogue.value = skills
    if (
      props.selectedSkillId &&
      !availableRecipes.value.some(skill => skill.id === props.selectedSkillId)
    )
      emit('update:selectedSkillId', '')
  } catch {
    if (allowed(current) && !signal.aborted) failure.value = tr('readError')
  } finally {
    if (allowed(current)) {
      loading.value = false
      emit('working', false)
    }
  }
}
watch(
  () => props.datasetId,
  () => void load(),
  { flush: 'sync' }
)
onBeforeUnmount(retire)
const toggle = () => {
  if (props.disabled || loading.value) return
  opened.value = !opened.value
  if (opened.value) void load()
  else retire()
}
const begin = (entry?: AiKnowledgeEntry, organization = false) => {
  if (!profile.value || props.disabled || loading.value) return
  if (organization && !dictionary.value?.canManage) return
  resetForm()
  shared.value = organization
  if (organization) kind.value = 'METRIC'
  editing.value = entry
  if (entry) {
    title.value = entry.title
    content.value = entry.content
    kind.value = entry.kind
    keywordText.value = entry.keywords.join('，')
    scoped.value = !!entry.datasetId
    formEnabled.value = entry.enabled
    stages.value = [...entry.stages]
    grain.value = entry.metric?.grain ?? ''
    unit.value = entry.metric?.unit ?? ''
  }
  formVisible.value = true
}
const beginCorrection = (entry?: AiKnowledgeEntry) => {
  const draft = props.correction?.trim()
  if (!draft || draft.length > 1000 || !props.datasetId || props.disabled || loading.value) return
  begin(entry)
  kind.value = 'METRIC'
  content.value = draft
}
const mutate = async (
  operation: (
    revision: number,
    signal: AbortSignal
  ) => Promise<AiKnowledgeProfile | AiMetricDictionary>,
  organization = false
) => {
  if (!profile.value || props.disabled || loading.value || !auth() || policyRuntimeBlocked()) return
  const source = organization ? dictionary.value : profile.value
  if (!source || (organization && !dictionary.value?.canManage)) return
  const current = epoch
  const id = props.datasetId
  reader?.abort()
  reader = new AbortController()
  const signal = reader.signal
  loading.value = true
  emit('working', true)
  failure.value = ''
  try {
    const result = await operation(source.revision, signal)
    if (!allowed(current) || signal.aborted || id !== props.datasetId) return
    if ('canManage' in result) dictionary.value = result
    else profile.value = result
    if (
      props.selectedSkillId &&
      !availableRecipes.value.some(skill => skill.id === props.selectedSkillId)
    )
      emit('update:selectedSkillId', '')
    resetForm()
    emit('changed')
  } catch {
    if (allowed(current) && !signal.aborted) failure.value = tr('writeError')
  } finally {
    if (allowed(current)) {
      loading.value = false
      emit('working', false)
    }
  }
}
const save = async () => {
  if (!title.value.trim() || !content.value.trim() || (scoped.value && !props.datasetId)) return
  const isMetric = kind.value === 'METRIC'
  if (isMetric && (!grain.value.trim() || !unit.value.trim() || !props.datasetId)) {
    failure.value = tr('requiredMetric')
    return
  }
  const keywords = [
    ...new Set(
      keywordText.value
        .split(/[,，、]/)
        .map(item => item.trim())
        .filter(Boolean)
    )
  ]
  if (keywords.length > 8 || keywords.some(item => item.length < 2 || item.length > 32)) {
    failure.value = tr('keywordError')
    return
  }
  const id = props.datasetId
  const value = {
    id: editing.value?.id,
    kind: kind.value,
    title: title.value.trim(),
    content: content.value.trim(),
    datasetId: isMetric || scoped.value ? id : null,
    metric: isMetric ? { grain: grain.value.trim(), unit: unit.value.trim() } : undefined,
    keywords,
    stages: kind.value === 'RECIPE' ? [...stages.value] : [],
    enabled: formEnabled.value
  }
  if (shared.value) {
    const current = epoch
    if (!isMetric || !dictionary.value?.canManage) return
    try {
      await ElMessageBox.confirm(tr('publishWarning'), tr('publish'), { type: 'warning' })
    } catch {
      return
    }
    if (!allowed(current) || id !== props.datasetId) return
    await mutate(
      (expectedRevision, signal) => publishAiMetric(id, { ...value, expectedRevision }, signal),
      true
    )
  } else {
    await mutate((expectedRevision, signal) =>
      saveAiKnowledge(id, { ...value, expectedRevision }, signal)
    )
  }
}
const subscribe = (checked: boolean) => {
  const id = props.datasetId
  if (!id || !dictionary.value) return
  void mutate((revision, signal) => subscribeAiMetricDictionary(id, checked, revision, signal))
}
const removeShared = async (entry: AiKnowledgeEntry) => {
  const current = epoch
  const id = props.datasetId
  try {
    await ElMessageBox.confirm(tr('unpublishWarning'), tr('unpublish'), {
      type: 'warning'
    })
  } catch {
    return
  }
  if (!allowed(current) || id !== props.datasetId) return
  await mutate((revision, signal) => unpublishAiMetric(id, entry.id, revision, signal), true)
}
const forget = async (entry: AiKnowledgeEntry) => {
  const current = epoch
  try {
    await ElMessageBox.confirm(tr('forgetBody'), tr('forgetTitle'), { type: 'warning' })
  } catch {
    return
  }
  if (!allowed(current)) return
  const id = props.datasetId
  await mutate((revision, signal) => removeAiKnowledge(id, entry.id, revision, signal))
}
const restore = async (entry: AiKnowledgeEntry) => {
  const current = epoch
  try {
    await ElMessageBox.confirm(tr('restoreWarning'), tr('restore'), { type: 'warning' })
  } catch {
    return
  }
  if (!allowed(current)) return
  const id = props.datasetId
  await mutate((revision, signal) => restoreAiSkill(id, entry.id, entry.version, revision, signal))
}
const forgetAll = async () => {
  const current = epoch
  try {
    await ElMessageBox.confirm(tr('clearWarning'), tr('clearConfirm'), { type: 'warning' })
  } catch {
    return
  }
  if (!allowed(current)) return
  await mutate(clearAiKnowledge)
}
const remember = async () => {
  const proposal = props.proposal
  const current = epoch
  if (!proposal) return
  try {
    await ElMessageBox.confirm(tr('layoutBody'), tr('layoutTitle'), { type: 'info' })
  } catch {
    return
  }
  if (!allowed(current) || props.proposal !== proposal) return
  await mutate((revision, signal) => rememberAiReport(proposal, revision, tr('layoutName'), signal))
}
</script>

<template>
  <section class="knowledge-panel">
    <div class="knowledge-heading">
      <strong>{{ tr('skills') }}</strong>
      <el-button text size="small" :disabled="disabled || loading" @click="toggle">
        {{ opened ? tr('hide') : tr('manage') }}
      </el-button>
    </div>
    <el-checkbox
      :model-value="props.enabled"
      :disabled="disabled || loading"
      @change="value => emit('update:enabled', !!value)"
      >{{ tr('useMemory') }}</el-checkbox
    >
    <p class="knowledge-hint">{{ tr('consent') }}</p>
    <div v-if="opened" class="knowledge-body">
      <p v-if="loading" class="knowledge-hint">{{ tr('loading') }}</p>
      <p v-if="failure" role="alert" class="knowledge-error">{{ failure }}</p>
      <AiKnowledgeForget v-if="failure && !profile && !loading" @cleared="emit('changed')" />
      <el-button size="small" :disabled="disabled || loading" @click="load">{{
        tr('reload')
      }}</el-button>
      <template v-if="profile">
        <el-select
          :model-value="selectedSkillId"
          :placeholder="tr('resolve')"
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
        <p class="knowledge-hint">{{ tr('explicit') }}</p>
        <details v-if="dictionary">
          <summary>{{ tr('dictionary') }}（{{ dictionary.entries.length }}）</summary>
          <el-checkbox
            :model-value="profile.subscribed"
            :disabled="disabled || loading || formVisible"
            @change="value => subscribe(!!value)"
            >{{ tr('subscribe') }}</el-checkbox
          >
          <p class="knowledge-hint">{{ tr('subscriptions') }}</p>
          <el-button
            v-if="dictionary.canManage"
            size="small"
            :disabled="disabled || loading"
            @click="begin(undefined, true)"
            >{{ tr('newShared') }}</el-button
          >
          <div v-for="entry in dictionary.entries" :key="entry.id" class="knowledge-entry">
            <strong
              >{{ entry.title }} · v{{ entry.version }}
              {{ entry.enabled ? '' : tr('disabled') }}</strong
            >
            <span class="knowledge-hint">{{ entry.metric?.grain }} · {{ entry.metric?.unit }}</span>
            <span v-if="entry.keywords.length" class="knowledge-hint"
              >{{ tr('aliases') }} {{ entry.keywords.join('、') }}</span
            >
            <span class="knowledge-content">{{ entry.content }}</span>
            <div v-if="dictionary.canManage">
              <el-button
                text
                size="small"
                :disabled="disabled || loading"
                @click="begin(entry, true)"
                >{{ tr('revise') }}</el-button
              >
              <el-button
                text
                size="small"
                :disabled="disabled || loading"
                @click="removeShared(entry)"
                >{{ tr('remove') }}</el-button
              >
            </div>
          </div>
        </details>
        <p v-else-if="datasetId" class="knowledge-hint">{{ tr('unavailable') }}</p>
        <strong>{{ tr('personal') }}</strong>
        <div class="knowledge-actions">
          <el-button size="small" :disabled="disabled || loading" @click="begin()">{{
            tr('new')
          }}</el-button>
          <el-button
            v-if="datasetId && correction?.trim()"
            size="small"
            :disabled="disabled || loading || (correction?.trim().length ?? 0) > 1000"
            @click="beginCorrection()"
            >{{ tr('newCorrection') }}</el-button
          >
          <el-button
            v-if="proposal"
            size="small"
            :disabled="disabled || loading"
            @click="remember"
            >{{ tr('remember') }}</el-button
          >
          <el-button size="small" text :disabled="disabled || loading" @click="forgetAll">{{
            tr('clear')
          }}</el-button>
        </div>
        <div v-for="entry in profile.entries" :key="entry.id" class="knowledge-entry">
          <strong>{{ entry.title }}</strong>
          <span class="knowledge-hint"
            >{{
              entry.kind === 'RECIPE'
                ? 'Skill'
                : entry.kind === 'PREFERENCE'
                ? tr('preference')
                : entry.kind === 'METRIC'
                ? tr('metric')
                : tr('personalRule')
            }}
            · {{ entry.datasetId ? tr('selected') : tr('global') }} · v{{ entry.version }} ·
            {{ entry.enabled ? tr('enabled') : tr('disabled') }}</span
          >
          <span v-if="entry.metric" class="knowledge-hint"
            >{{ entry.metric.grain }} · {{ entry.metric.unit }}
            {{ entry.keywords.join('、') }}</span
          >
          <span class="knowledge-content">{{ entry.content }}</span>
          <div>
            <el-button text size="small" :disabled="disabled || loading" @click="begin(entry)">{{
              entry.kind === 'METRIC' ? tr('correct') : tr('edit')
            }}</el-button>
            <el-button
              v-if="entry.kind === 'METRIC' && correction?.trim()"
              text
              size="small"
              :disabled="disabled || loading || (correction?.trim().length ?? 0) > 1000"
              @click="beginCorrection(entry)"
              >{{ tr('correctWithInput') }}</el-button
            >
            <el-button text size="small" :disabled="disabled || loading" @click="forget(entry)">{{
              tr('remove')
            }}</el-button>
          </div>
        </div>
        <details v-if="profile.versions.length">
          <summary>{{ tr('history') }}</summary>
          <div
            v-for="version in profile.versions"
            :key="version.id + ':' + version.version"
            class="knowledge-entry"
          >
            <strong>{{ version.title }} · v{{ version.version }}</strong>
            <span v-if="version.metric" class="knowledge-hint"
              >{{ version.metric.grain }} · {{ version.metric.unit }}</span
            >
            <span class="knowledge-content">{{ version.content }}</span>
            <el-button
              size="small"
              text
              :disabled="disabled || loading"
              @click="restore(version)"
              >{{ tr('restoreAsNew') }}</el-button
            >
          </div>
        </details>
        <p v-if="!profile.entries.length" class="knowledge-hint">{{ tr('empty') }}</p>
        <div v-if="formVisible" class="knowledge-form">
          <strong>{{ shared ? tr('editShared') : tr('editPersonal') }}</strong>
          <p v-if="kind === 'METRIC' && !shared" class="knowledge-hint">
            {{ tr('keepRules') }}
          </p>
          <el-select v-model="kind" :disabled="shared || !!editing || disabled || loading">
            <el-option :label="tr('metric')" value="METRIC" :disabled="!datasetId" />
            <el-option :label="tr('personalRule')" value="BUSINESS_RULE" />
            <el-option :label="tr('preference')" value="PREFERENCE" />
            <el-option :label="tr('skill')" value="RECIPE" />
          </el-select>
          <el-input
            v-model="title"
            maxlength="80"
            :placeholder="tr('name')"
            :disabled="disabled || loading"
          />
          <template v-if="kind === 'METRIC'">
            <el-input
              v-model="grain"
              maxlength="80"
              :placeholder="tr('grain')"
              :disabled="disabled || loading"
            />
            <el-input
              v-model="unit"
              maxlength="24"
              :placeholder="tr('unit')"
              :disabled="disabled || loading"
            />
            <p class="knowledge-hint">{{ tr('calculation') }}</p>
          </template>
          <el-input
            v-model="content"
            type="textarea"
            :rows="4"
            maxlength="1000"
            :placeholder="tr('body')"
            :disabled="disabled || loading"
          />
          <el-input
            v-model="keywordText"
            maxlength="260"
            :placeholder="kind === 'METRIC' ? tr('metricAliases') : tr('keywords')"
            :disabled="disabled || loading"
          />
          <el-checkbox
            v-if="kind !== 'METRIC'"
            v-model="scoped"
            :disabled="!!editing || !datasetId || disabled || loading"
            >{{ tr('scope') }}</el-checkbox
          >
          <el-checkbox v-model="formEnabled" :disabled="disabled || loading">{{
            tr('enable')
          }}</el-checkbox>
          <template v-if="kind === 'RECIPE'">
            <el-select
              v-model="stages"
              multiple
              :placeholder="tr('stages')"
              :disabled="disabled || loading"
            >
              <el-option
                v-for="stage in catalogue?.stages"
                :key="stage.id"
                :label="stage.title"
                :value="stage.id"
              />
            </el-select>
            <p class="knowledge-hint">{{ tr('mandatory') }}</p>
          </template>
          <div class="knowledge-actions">
            <el-button
              size="small"
              type="primary"
              :disabled="
                disabled ||
                loading ||
                !title.trim() ||
                !content.trim() ||
                (kind === 'RECIPE' && !stages.length)
              "
              @click="save"
              >{{ shared ? tr('saveShared') : tr('savePersonal') }}</el-button
            >
            <el-button size="small" :disabled="loading" @click="resetForm">{{
              tr('cancel')
            }}</el-button>
          </div>
        </div>
      </template>
      <details v-if="catalogue">
        <summary>{{ tr('builtin') }}</summary>
        <div v-for="skill in catalogue.nativeSkills" :key="skill.id" class="knowledge-entry">
          <strong>{{ skill.name }}</strong>
          <span class="knowledge-hint"
            >{{ tr('version') }} {{ skill.version }} · {{ skill.retrySafety }}</span
          >
        </div>
        <div v-for="stage in catalogue.stages" :key="stage.id" class="knowledge-hint">
          {{ stage.title }} · {{ stage.execution }}
        </div>
      </details>
    </div>
  </section>
</template>

<style scoped>
.knowledge-panel,
.knowledge-body,
.knowledge-form {
  display: grid;
  gap: 8px;
}
.knowledge-heading,
.knowledge-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}
.knowledge-heading {
  justify-content: space-between;
}
.knowledge-entry {
  display: grid;
  gap: 3px;
  padding: 8px;
  border: 1px solid #dee0e3;
  border-radius: 6px;
}
.knowledge-hint {
  font-size: 12px;
  line-height: 1.5;
  color: #646a73;
  overflow-wrap: anywhere;
}
.knowledge-content {
  font-size: 12px;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  max-height: 100px;
  overflow: auto;
}
.knowledge-error {
  color: #d54941;
  font-size: 12px;
}
</style>
