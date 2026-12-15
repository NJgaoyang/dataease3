interface LayerItem {
  id: string
  title?: string
  name?: string
  component?: string
  expand?: boolean
  isShow?: boolean
  isLock?: boolean
  propValue?: LayerItem[]
  componentData?: LayerItem[]
}

interface CanvasLayer {
  id: string
  component: string
  style: Record<string, number | string>
  isLock: boolean
  isShow: boolean
  y: number
  sizeY: number
  propValue: unknown
  request?: unknown
  isPlugin?: boolean
}
