const escapeHtml = (value: unknown): string =>
  String(value ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;')

export const renderQuotaTemplate = (row: { id: string | number; name: string }): string =>
  `<span id="changeText-${escapeHtml(row.id)}" style="background: #00D6B933; color: #04b49c;"><span class="mceNonEditable" contenteditable="false" data-mce-content="[${escapeHtml(row.name)}]">[${escapeHtml(row.name)}]</span></span>`

export const renderContentTemplate = (quota: string, t: (key: string) => string): string =>
  `<p><span style="font-family: 'PingFang SC'; font-size: 14px; background-color: #ffffff;">${escapeHtml(t('cron.to'))} <span id="changeText-0" style="background: #3370FF33; color: #2b5fd9;"><span class="mceNonEditable" contenteditable="false" data-mce-content="[检测时间]">[检测时间]</span></span><span id="attachValue">&nbsp;</span>, ${escapeHtml(t('threshold.attention_quota_tip'))} ( ${quota} ) , ${escapeHtml(t('threshold.trigger_alarm'))}： <span id="changeText-1" style="background: #3370FF33; color: #2b5fd9;"><span class="mceNonEditable" contenteditable="false" data-mce-content="[触发告警]">[触发告警]</span></span><span id="attachValue">&nbsp;</span>${escapeHtml(t('threshold.pay_attention_in_time'))}</span></p><p><span id="changeText-2" style="background: #3370FF33; color: #2b5fd9;"><span class="mceNonEditable" contenteditable="false" data-mce-content="[告警数据]">[告警数据]</span></span></p>`
