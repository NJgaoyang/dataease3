<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus-secondary'
import { useI18n } from '@/hooks/web/useI18n'
import { useI18n as useLocalI18n } from 'vue-i18n'
import {
  aiFailureKey,
  createAiDraft,
  discoverAiModels,
  getAiModel,
  saveAiModel,
  testAiCandidate,
  testAiVisionCandidate,
  testAiFallback,
  type AiCandidate,
  type AiModel
} from '@/api/aiService'

const props = defineProps<{ model?: AiModel }>()
const emit = defineEmits<{ close: []; saved: [] }>()
const { t } = useI18n()
const { t: visionText } = useLocalI18n({
  useScope: 'local',
  fallbackLocale: 'en',
  messages: {
    'zh-CN': {
      fallback: '备用模型标识（选填）',
      fallbackHint:
        '留空关闭。先测试主模型，再验证同地址、同密钥的备用模型。前台流式请求首次遇到限流或上游不可用时，允许将相同内容交给备用模型。需有剩余重试次数。',
      fallbackImage: '允许备用模型接收图片，并验证视觉能力',
      fallbackTest: '测试备用模型',
      fallbackPassed: '备用模型流式工具测试通过，保存后生效。',
      fallbackFailed: '备用模型验证失败，请核对标识和能力。',
      name: '图片还原能力',
      test: '测试视觉与流式工具调用',
      hint: '向当前模型发送随机色块，验证能否从流式响应中读取正确的工具参数。测试不会上传业务数据或修改模型状态。',
      passed: '视觉与流式工具调用通过。图片还原效果仍需使用实际报表验证。',
      failed: '视觉与流式工具调用测试失败。'
    },
    tw: {
      fallback: '備用模型識別碼（選填）',
      fallbackHint:
        '留空關閉。先測試主模型，再驗證相同位址與金鑰的備用模型。前台串流請求首次遇到限流或服務不可用時，允許將相同內容交給備用模型。需有剩餘重試次數。',
      fallbackImage: '允許備用模型接收圖片並驗證視覺能力',
      fallbackTest: '測試備用模型',
      fallbackPassed: '備用模型串流工具測試通過，儲存後生效。',
      fallbackFailed: '備用模型驗證失敗，請核對識別碼和能力。',
      name: '圖片還原能力',
      test: '測試視覺與串流工具呼叫',
      hint: '向目前模型送出隨機色塊，檢查串流回應中的工具參數。測試不會上傳業務資料或修改模型狀態。',
      passed: '視覺與串流工具呼叫通過。圖片還原效果仍需使用實際報表驗證。',
      failed: '視覺與串流工具呼叫測試失敗。'
    },
    en: {
      fallback: 'Fallback model identifier (optional)',
      fallbackHint:
        'Leave empty to disable. Test the primary model first. Allow the same content to go to a tested model on the same endpoint and key if the first interactive stream request is rate limited or unavailable. Requires an available retry.',
      fallbackImage: 'Allow images on the fallback model and test vision support',
      fallbackTest: 'Test fallback model',
      fallbackPassed: 'Streaming tool probe passed. Save to activate.',
      fallbackFailed: 'Fallback test failed. Check the identifier and model capabilities.',
      name: 'Image support',
      test: 'Test vision and streaming tool calls',
      hint: 'Send a random color swatch to this model and verify the streamed tool arguments. No business data is sent or model settings changed.',
      passed: 'Vision and streaming tool calls passed. Verify layout accuracy with a real report.',
      failed: 'Vision and streaming tool call test failed.'
    }
  }
})
const tr = (key: string, args: Record<string, unknown> = {}) => t(`ai_service.${key}`, args)
const visible = ref(true)
const ready = ref(false)
const loadFailed = ref(false)
const loading = ref(false)
const saving = ref(false)
const discovering = ref(false)
const testing = ref(false)
const testingFallback = ref(false)
const fallbackResult = ref('')
const fallbackBaseline = ref('')
let fallbackTimer: ReturnType<typeof setTimeout> | undefined
const testingVision = ref(false)
const visionResult = ref('')
const showKey = ref(false)
const manual = ref(false)
const choices = ref<string[]>([])
const discoveryError = ref('')
const discoveryState = ref('')
const testState = ref('')
const testError = ref('')
const basic = ref(false)
const structured = ref(false)
const baseline = ref('')
const connectionBaseline = ref('')
const qualifiedBaseline = ref(false)
const candidate = reactive<AiCandidate>({
  id: '',
  name: '',
  provider: 'OPENAI_COMPATIBLE',
  baseUrl: '',
  apiKey: '',
  modelIdentifier: '',
  fallbackIdentifier: '',
  fallbackVision: false,
  processingLocation: 'UNKNOWN',
  processingNote: ''
})
let generation = 0
let controller: AbortController | undefined
let proofExpires = 0
let proofTimer: ReturnType<typeof setTimeout> | undefined
const serialize = () => JSON.stringify(candidate)
const connection = () =>
  JSON.stringify([
    candidate.provider,
    candidate.baseUrl,
    candidate.apiKey,
    candidate.modelIdentifier
  ])
const editing = computed(() => Boolean(props.model))
const canConnect = computed(
  () =>
    ready.value &&
    /^https?:\/\//.test(candidate.baseUrl) &&
    (Boolean(candidate.apiKey) || Boolean(props.model?.keyConfigured))
)
const qualified = computed(
  () =>
    (qualifiedBaseline.value && connection() === connectionBaseline.value) ||
    Boolean(candidate.testProof && proofExpires > Date.now())
)
const fallbackChoice = () =>
  JSON.stringify([candidate.fallbackIdentifier?.trim(), candidate.fallbackVision])
const canTestFallback = computed(
  () =>
    qualified.value &&
    !testing.value &&
    !discovering.value &&
    !testingVision.value &&
    !testingFallback.value &&
    !saving.value &&
    Boolean(candidate.fallbackIdentifier?.trim()) &&
    candidate.fallbackIdentifier?.trim().toLowerCase() !==
      candidate.modelIdentifier.trim().toLowerCase()
)
const fallbackReady = computed(
  () =>
    !candidate.fallbackIdentifier?.trim() ||
    Boolean(candidate.fallbackTestProof) ||
    (qualifiedBaseline.value &&
      !candidate.testProof &&
      connection() === connectionBaseline.value &&
      fallbackChoice() === fallbackBaseline.value)
)
const canSave = computed(
  () =>
    ready.value &&
    Boolean(candidate.name.trim()) &&
    Boolean(candidate.modelIdentifier.trim()) &&
    !testingFallback.value &&
    fallbackReady.value &&
    qualified.value
)
const dirty = computed(
  () => ready.value && (serialize() !== baseline.value || testState.value === 'PASSED')
)
const cancelWork = () => {
  generation++
  controller?.abort()
  controller = undefined
  discovering.value = false
  testing.value = false
  testingVision.value = false
  testingFallback.value = false
}
const resetFallback = () => {
  if (testingFallback.value) cancelWork()
  clearTimeout(fallbackTimer)
  candidate.fallbackTestProof = undefined
  fallbackResult.value = ''
  if (!candidate.fallbackIdentifier?.trim()) candidate.fallbackVision = false
}
const probeFallback = async () => {
  if (!canTestFallback.value) return
  cancelWork()
  resetFallback()
  const current = generation
  controller = new AbortController()
  testingFallback.value = true
  try {
    const result = await testAiFallback({ ...candidate }, controller.signal)
    if (current !== generation) return
    if (result.testProof) {
      candidate.fallbackTestProof = result.testProof
      fallbackResult.value = visionText('fallbackPassed')
      fallbackTimer = setTimeout(resetFallback, 9 * 60 * 1000)
    } else {
      fallbackResult.value = visionText('fallbackFailed') + ' ' + tr(aiFailureKey(result.errorCode))
    }
  } catch {
    if (current === generation) fallbackResult.value = visionText('fallbackFailed')
  } finally {
    if (current === generation) testingFallback.value = false
  }
}
const invalidate = (clearIdentifier: boolean, address = false) => {
  cancelWork()
  resetFallback()
  candidate.testProof = undefined
  clearTimeout(proofTimer)
  proofExpires = 0
  qualifiedBaseline.value = false
  testState.value = ''
  visionResult.value = ''
  testError.value = ''
  basic.value = false
  structured.value = false
  if (clearIdentifier) {
    choices.value = []
    candidate.modelIdentifier = ''
    candidate.fallbackIdentifier = ''
    candidate.fallbackVision = false
    discoveryError.value = ''
    discoveryState.value = ''
  }
  if (address) {
    candidate.processingLocation = 'UNKNOWN'
    candidate.processingNote = ''
  }
}
const discover = async () => {
  if (!canConnect.value || discovering.value || testing.value || testingVision.value) return
  cancelWork()
  const current = generation
  controller = new AbortController()
  discovering.value = true
  discoveryError.value = ''
  discoveryState.value = ''
  try {
    const result = await discoverAiModels({ ...candidate }, controller.signal)
    if (current !== generation) return
    choices.value = result
    discoveryState.value = result.length ? 'LOADED' : 'EMPTY'
    discoveryError.value = result.length
      ? tr('discovery_loaded', { count: result.length })
      : tr('empty_discovery')
  } catch (error) {
    if (current === generation) {
      discoveryState.value = 'FAILED'
      discoveryError.value = typeof error === 'string' ? error : tr('discover_failed')
    }
  } finally {
    if (current === generation) discovering.value = false
  }
}
const test = async () => {
  if (!canConnect.value || !candidate.modelIdentifier.trim() || testing.value) return
  cancelWork()
  const current = generation
  controller = new AbortController()
  testing.value = true
  resetFallback()
  candidate.testProof = undefined
  testState.value = ''
  testError.value = ''
  try {
    const result = await testAiCandidate({ ...candidate }, controller.signal)
    if (current !== generation) return
    basic.value = result.basic
    structured.value = result.structured
    if (result.basic && result.structured && result.testProof) {
      candidate.testProof = result.testProof
      proofExpires = Date.now() + 9 * 60 * 1000
      clearTimeout(proofTimer)
      proofTimer = setTimeout(() => {
        candidate.testProof = undefined
        testState.value = ''
        proofExpires = 0
      }, 9 * 60 * 1000)
      testState.value = 'PASSED'
    } else {
      testState.value = 'FAILED'
      testError.value = tr(aiFailureKey(result.errorCode))
    }
  } catch (error) {
    if (current === generation) {
      testState.value = 'FAILED'
      testError.value = typeof error === 'string' ? error : tr('test_failed')
    }
  } finally {
    if (current === generation) testing.value = false
  }
}
const testVision = async () => {
  if (
    !canConnect.value ||
    !candidate.modelIdentifier.trim() ||
    testing.value ||
    testingVision.value ||
    discovering.value ||
    saving.value
  )
    return
  cancelWork()
  const current = generation
  controller = new AbortController()
  testingVision.value = true
  visionResult.value = ''
  try {
    const result = await testAiVisionCandidate({ ...candidate }, controller.signal)
    if (current !== generation) return
    visionResult.value =
      result.basic && result.structured
        ? visionText('passed')
        : visionText('failed') + ' ' + tr(aiFailureKey(result.errorCode))
  } catch {
    if (current === generation) visionResult.value = visionText('failed')
  } finally {
    if (current === generation) testingVision.value = false
  }
}
const clear = () => {
  cancelWork()
  resetFallback()
  clearTimeout(proofTimer)
  candidate.apiKey = ''
  candidate.testProof = undefined
  candidate.draftHandle = undefined
  choices.value = []
}
const close = async (done?: () => void) => {
  if (saving.value) return
  if (dirty.value) {
    try {
      await ElMessageBox.confirm(tr('discard_text'), tr('discard_title'), {
        confirmButtonText: tr('discard'),
        cancelButtonText: tr('keep_editing'),
        type: 'warning'
      })
    } catch {
      return
    }
  }
  clear()
  visible.value = false
  done?.()
  emit('close')
}
const save = async () => {
  if (!canSave.value || saving.value || testing.value || discovering.value) return
  saving.value = true
  try {
    await saveAiModel({ ...candidate }, editing.value)
    ElMessage.success(tr('save_success'))
    clear()
    emit('saved')
    emit('close')
  } catch (error) {
    // 维持稳定 ID 和候选内容，不因网络失败创建新的模型。
    if (typeof error !== 'string' && !(error as { response?: unknown })?.response) {
      try {
        await getAiModel(candidate.id)
        ElMessage.warning(tr('save_found'))
        emit('saved')
      } catch {
        ElMessage.warning(tr('save_unknown'))
      }
    }
  } finally {
    saving.value = false
  }
}
const initialize = async () => {
  loadFailed.value = false
  loading.value = true
  const current = generation
  try {
    if (props.model) {
      const m = await getAiModel(props.model.id)
      if (generation !== current) return
      Object.assign(candidate, {
        id: m.id,
        expectedVersion: m.rowVersion,
        expectedConfigRevision: m.configRevision,
        name: m.name,
        provider: m.provider,
        baseUrl: m.baseUrl,
        modelIdentifier: m.modelIdentifier,
        fallbackIdentifier: m.fallbackIdentifier ?? '',
        fallbackVision: m.fallbackVision ?? false,
        processingLocation: m.processingLocation,
        processingNote: m.processingNote ?? ''
      })
      fallbackBaseline.value = fallbackChoice()
      choices.value = [m.modelIdentifier]
      qualifiedBaseline.value = m.validated
      connectionBaseline.value = connection()
    } else {
      const draft = await createAiDraft()
      if (generation !== current) return
      Object.assign(candidate, draft)
    }
    baseline.value = serialize()
    ready.value = true
  } catch {
    if (current === generation) loadFailed.value = true
  } finally {
    if (current === generation) loading.value = false
  }
}
onMounted(initialize)
onBeforeUnmount(clear)
</script>

<template>
  <el-drawer
    v-model="visible"
    :title="tr(editing ? 'edit' : 'add')"
    size="600px"
    :before-close="close"
    :close-on-click-modal="false"
    :close-on-press-escape="!saving"
    class="ai-model-drawer"
  >
    <el-skeleton v-if="loading" :rows="8" animated />
    <div v-else-if="loadFailed" role="alert">
      <p>{{ tr('load_failed') }}</p>
      <el-button @click="initialize">{{ tr('refresh') }}</el-button>
    </div>
    <el-form
      v-else
      label-position="top"
      :disabled="saving || !ready"
      class="ai-model-form"
      @submit.prevent="save"
    >
      <el-form-item :label="tr('model_name')" required>
        <el-input v-model="candidate.name" :maxlength="128" :placeholder="tr('name_placeholder')" />
      </el-form-item>
      <el-form-item :label="tr('provider')" required>
        <el-select v-model="candidate.provider" @change="invalidate(true)"
          ><el-option value="OPENAI_COMPATIBLE" :label="tr('openai')"
        /></el-select>
      </el-form-item>
      <el-form-item :label="tr('address')" required>
        <el-input
          v-model="candidate.baseUrl"
          :maxlength="2048"
          :placeholder="tr('address_placeholder')"
          @input="invalidate(true, true)"
        />
      </el-form-item>
      <el-form-item :label="tr('key')" :required="!editing">
        <el-input
          v-model="candidate.apiKey"
          :type="showKey ? 'text' : 'password'"
          autocomplete="new-password"
          :maxlength="4096"
          :placeholder="tr(editing ? 'key_keep' : 'key_placeholder')"
          @input="invalidate(true)"
        >
          <template #suffix
            ><el-button
              link
              type="primary"
              :aria-label="tr(showKey ? 'hide' : 'show')"
              @click="showKey = !showKey"
              >{{ tr(showKey ? 'hide' : 'show') }}</el-button
            ></template
          >
        </el-input>
      </el-form-item>
      <el-button
        class="ai-discover"
        :loading="discovering"
        :disabled="!canConnect || testing || testingFallback"
        @click="discover"
        >{{ tr(discovering ? 'discovering' : 'discover') }}</el-button
      >
      <p
        v-if="discoveryError"
        role="status"
        class="ai-catalog-result"
        :class="{
          'ai-passed': discoveryState === 'LOADED',
          'ai-failed': discoveryState === 'FAILED'
        }"
      >
        {{ discoveryError }}
      </p>
      <el-form-item>
        <template #label
          ><div class="ai-field-label">
            <span>{{ tr('identifier') }} <span class="ai-required" aria-hidden="true">*</span></span
            ><el-button link type="primary" @click="manual = !manual">{{
              tr(manual ? 'from_list' : 'manual')
            }}</el-button>
          </div></template
        >
        <el-input
          v-if="manual"
          v-model="candidate.modelIdentifier"
          :maxlength="256"
          :placeholder="tr('manual_placeholder')"
          @input="invalidate(false)"
        />
        <el-select
          v-else
          v-model="candidate.modelIdentifier"
          :disabled="!choices.length"
          :placeholder="tr(choices.length ? 'choose_model' : 'discover_first')"
          @change="invalidate(false)"
        >
          <el-option v-for="choice in choices" :key="choice" :value="choice" :label="choice" />
        </el-select>
      </el-form-item>
      <el-form-item :label="visionText('fallback')">
        <el-input v-model="candidate.fallbackIdentifier" :maxlength="256" @input="resetFallback" />
        <p class="ai-form-hint">{{ visionText('fallbackHint') }}</p>
        <el-checkbox
          v-if="candidate.fallbackIdentifier?.trim()"
          v-model="candidate.fallbackVision"
          @change="resetFallback"
        >
          {{ visionText('fallbackImage') }}
        </el-checkbox>
        <el-button
          v-if="candidate.fallbackIdentifier?.trim()"
          :loading="testingFallback"
          :disabled="!canTestFallback"
          @click="probeFallback"
        >
          {{ visionText('fallbackTest') }}
        </el-button>
        <p v-if="fallbackResult" class="ai-form-hint" role="status">{{ fallbackResult }}</p>
      </el-form-item>
      <el-form-item :label="tr('location')">
        <el-select v-model="candidate.processingLocation"
          ><el-option
            v-for="location in ['UNKNOWN', 'PUBLIC', 'PRIVATE', 'GATEWAY', 'UNVERIFIED']"
            :key="location"
            :value="location"
            :label="tr(location)"
        /></el-select>
        <p class="ai-form-hint">{{ tr('location_hint') }}</p>
      </el-form-item>
      <el-form-item :label="tr('location_note')"
        ><el-input
          v-model="candidate.processingNote"
          :maxlength="512"
          :placeholder="tr('note_placeholder')"
      /></el-form-item>
      <el-form-item :label="visionText('name')">
        <el-button
          :loading="testingVision"
          :disabled="
            !canConnect ||
            !candidate.modelIdentifier.trim() ||
            testing ||
            discovering ||
            testingFallback ||
            saving
          "
          @click="testVision"
        >
          {{ visionText('test') }}
        </el-button>
        <p class="ai-form-hint">{{ visionText('hint') }}</p>
        <p v-if="visionResult" class="ai-form-hint" role="status">{{ visionResult }}</p>
      </el-form-item>
      <el-alert
        v-if="testState === 'FAILED'"
        type="error"
        :closable="false"
        :title="testError || tr('test_failed')"
      />
      <p v-if="testState" class="ai-form-hint">
        {{ tr('basic') }}：{{ tr(basic ? 'PASSED' : 'FAILED') }} · {{ tr('structured') }}：{{
          tr(structured ? 'PASSED' : 'FAILED')
        }}
      </p>
    </el-form>
    <template #footer
      ><div class="ai-drawer-footer">
        <div class="ai-test-feedback">
          <el-button
            :loading="testing"
            :disabled="
              !canConnect ||
              !candidate.modelIdentifier ||
              discovering ||
              saving ||
              testingVision ||
              testingFallback
            "
            @click="test"
            >{{ tr(testing ? 'testing' : testState === 'FAILED' ? 'retest' : 'test') }}</el-button
          ><span
            v-if="testState"
            :class="testState === 'PASSED' ? 'ai-passed' : 'ai-failed'"
            :title="testState === 'PASSED' ? tr('test_passed_detail') : testError"
            role="status"
            >{{ tr(testState) }}</span
          >
        </div>
        <div>
          <el-button :disabled="saving" @click="close()">{{ tr('cancel') }}</el-button
          ><el-button
            type="primary"
            :loading="saving"
            :disabled="!canSave || testing || discovering || testingVision"
            @click="save"
            >{{ tr('save') }}</el-button
          >
        </div>
      </div></template
    >
  </el-drawer>
</template>
<style scoped lang="less">
.ai-model-form {
  .ed-form-item {
    margin-bottom: 20px;
  }
  .ed-select {
    width: 100%;
  }
}
.ai-field-label {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: 100%;
}
:deep(.ed-form-item__label) {
  width: 100%;
}
.ai-required {
  color: var(--ed-color-danger);
  margin-left: 4px;
}
.ai-discover {
  margin-bottom: 20px;
}
.ai-form-hint {
  color: var(--ed-text-color-secondary);
  font-size: 12px;
  line-height: 20px;
  margin: 6px 0 0;
}
.ai-drawer-footer {
  display: flex;
  justify-content: space-between;
  gap: 12px;
}
.ai-test-feedback {
  display: flex;
  align-items: center;
  gap: 12px;
}
.ai-passed {
  color: var(--ed-color-success);
  font-size: 14px;
}
.ai-failed {
  color: var(--ed-color-danger);
  font-size: 14px;
}
.ai-catalog-result {
  margin: -12px 0 20px;
  font-size: 12px;
  line-height: 20px;
}
</style>
