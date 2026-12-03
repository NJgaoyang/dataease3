import { h } from 'vue'
import { ElButton, ElMessage, ElMessageBox } from 'element-plus-secondary'

interface TemporaryCredential {
  userId: string
  account: string
  password: string
  expiresAt: number
}

export const showTemporaryCredential = async (
  credential: TemporaryCredential,
  t: (key: string) => string,
  copy: (text: string) => Promise<unknown>
) => {
  if (!credential?.password) return
  await ElMessageBox.alert(
    h('div', [
      h('p', t('user.temporary_pwd_notice')),
      h('p', { style: { userSelect: 'text', overflowWrap: 'anywhere' } }, credential.password),
      h(ElButton, {
        onClick: async () => {
          try {
            await copy(credential.password)
            ElMessage.success(t('common.copy_success'))
          } catch {
            ElMessage.warning(t('common.copy_unsupported'))
          }
        }
      }, () => t('common.copy'))
    ]),
    t('user.temporary_pwd_title'),
    { confirmButtonText: t('common.sure'), showClose: false, closeOnClickModal: false }
  ).catch(() => {})
}
