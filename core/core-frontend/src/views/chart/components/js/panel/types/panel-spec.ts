import type { BaseMark, TooltipItemValue, LabelTransform } from '@antv/g2/lib/spec'

// DataEase composes marks into views and flex layouts before handing the spec to G2.
export interface PanelSpec extends BaseMark<'auto', string> {
  children?: PanelSpec[]
  ratio?: number[]
  direction?: 'row' | 'col'
  labelTransform?: (LabelTransform | { type: 'exceedAdjust' })[]
  scale?: Record<
    string,
    import('@antv/g2/lib/spec').Scale & {
      nice?: boolean
      clamp?: boolean
      padding?: number
      paddingInner?: number
      paddingOuter?: number
      dataeaseMixAxis?: number
      dataeaseMixAxisSource?: boolean
      dataeaseMixAxisState?: () => import('../charts/g2/mix/axis-alignment').MixAxisState
      dataeaseAssistAxis?: number
      dataeaseAssistSource?: boolean
      dataeaseAreaSource?: string
      dataeaseAreaTarget?: string
    }
  >
  autoFit?: boolean
}

export interface PanelTooltip {
  title: string
  items: (TooltipItemValue & {
    field?: string
    key?: string
    category?: string
    quotaList?: { id: string; value?: number }[]
    dynamicTooltipValue?: { fieldId: string; value: string }[]
    left?: boolean
    right?: boolean
    source?: { key: string }
    target?: { key: string }
    sourceLinks?: unknown[]
    targetLinks?: unknown[]
    data?: {
      quotaList?: { id: string }[]
      name?: string
      field?: string
      dynamicTooltipValue?: { fieldId: string; value: string }[]
    }
  })[]
}
