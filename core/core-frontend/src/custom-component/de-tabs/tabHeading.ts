// 标题属于整个 Tab 容器，放在组件上，避免切换到 mStyle 后丢失。
export interface TabHeading {
  enabled: boolean
  text: string
  fontSize: number
  color: string
  bold: boolean
  align: 'left' | 'center' | 'right'
}

export function resolveTabHeading(
  element: { tabHeading?: Partial<TabHeading>; name?: string; label?: string },
  dark = false
) {
  const config = element.tabHeading
  const text = typeof config?.text === 'string' ? config.text : ''
  const fontSize = Number.isFinite(config?.fontSize)
    ? Math.min(60, Math.max(10, config.fontSize))
    : 16
  const heading: TabHeading = {
    enabled: config?.enabled === true,
    text,
    fontSize,
    color: config?.color || (dark ? '#ffffff' : '#1f2329'),
    bold: config?.bold !== false,
    align: config?.align === 'center' || config?.align === 'right' ? config.align : 'left'
  }
  const fallback = element.name || element.label || ''
  const title = text.trim() || fallback
  const height = heading.enabled && title ? Math.ceil(fontSize * 1.5) + 4 : 0
  return { config: heading, title, fallback, height }
}
