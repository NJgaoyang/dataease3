<script setup lang="ts">
import { onBeforeUnmount, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus-secondary'
import { captureAuthScope } from '@/utils/authSessionScope'
import { policyRuntimeBlocked } from '@/config/axios/policyRuntime'
import { clearAiKnowledge, getAiKnowledgePrivacy } from '@/api/aiKnowledge'

const emit = defineEmits<{ (e: 'cleared'): void }>()
const { t } = useI18n({
  useScope: 'local',
  fallbackLocale: 'zh-CN',
  messages: {
    'zh-CN': {
      clear: '清除个人 AI 记忆',
      warning:
        '清除本组织内所有数据集的个人记忆、Skill、历史版本和指标字典订阅？此操作无法撤销。组织指标、已有报表、审计和模型记录不受影响。',
      done: '已清除个人 AI 记忆',
      failed: '未能确认清除结果，请检查账号和权限后重试。'
    },
    tw: {
      clear: '清除個人 AI 記憶',
      warning:
        '清除本組織內所有資料集的個人記憶、Skill、歷史版本和指標字典訂閱？此操作無法復原。組織指標、已有報表、稽核和模型記錄不受影響。',
      done: '已清除個人 AI 記憶',
      failed: '無法確認清除結果，請檢查帳號和權限後重試。'
    },
    en: {
      clear: 'Clear personal AI memory',
      warning:
        'Permanently clear your memories, skills, versions and dictionary subscriptions across all datasets in this organization? This leaves shared metrics, reports, audits and model logs intact.',
      done: 'Personal AI memory cleared',
      failed: 'Could not confirm deletion. Check your account and permissions, then try again.'
    }
  }
})
const busy = ref(false)
let reader: AbortController | undefined
onBeforeUnmount(() => reader?.abort())

const forget = async () => {
  if (busy.value || policyRuntimeBlocked()) return
  const current = captureAuthScope()
  reader = new AbortController()
  const signal = reader.signal
  const active = () => !signal.aborted && current() && !policyRuntimeBlocked()
  busy.value = true
  try {
    // Read the private revision only. A concurrent edit invalidates this confirmation.
    const { revision } = await getAiKnowledgePrivacy(signal)
    if (!active()) return
    try {
      await ElMessageBox.confirm(t('warning'), t('clear'), { type: 'warning' })
    } catch {
      return
    }
    if (!active()) return
    await clearAiKnowledge(revision, signal)
    if (!active()) return
    ElMessage.success(t('done'))
    emit('cleared')
  } catch {
    if (active()) ElMessage.error(t('failed'))
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <el-button text :loading="busy" @click="forget">{{ t('clear') }}</el-button>
</template>
