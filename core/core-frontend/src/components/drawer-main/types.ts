export interface DrawerOption {
  name?: string
  id?: string | number | boolean
  label?: string
  value?: string | number
  children?: DrawerOption[]
  disabled?: boolean
}
export interface DrawerFilterOption {
  type: string
  field: string
  title: string
  option?: DrawerOption[]
  disabled?: boolean
  operator?: string
  operate?: string
  property?: {
    multiple?: boolean
    placeholder?: string
    customPlaceholder?: string
    showCheckbox?: boolean
    checkStrictly?: boolean
    checkOnClickNode?: boolean
    clearable?: boolean
    showType?: string
    rangeSeparator?: string
    startPlaceholder?: string
    endPlaceholder?: string
    format?: string
    valueFormat?: string
    size?: string
    placement?: string
  }
}
