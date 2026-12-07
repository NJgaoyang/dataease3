import { useI18n } from '@/hooks/web/useI18n'
import request from '@/config/axios'
const { t } = useI18n()
export interface ShortcutRequest {
  keyword?: string
  type?: string
  asc?: boolean
  page?: number
}
interface TableColumn {
  field: string
  label: string
  type?: string
}
interface BusiRecord {
  columnList: TableColumn[]
  url: string
  busiList: string[]
}
class ShortcutOption {
  busiFlag: string
  busiRecordMap: {
    all: BusiRecord
    recent: BusiRecord
    store: BusiRecord
    // share: BusiRecord
  }

  constructor() {
    this.busiFlag = 'recent'
    this.busiRecordMap = {
      all: {
        url: '/dataVisualization/findAll',
        busiList: ['panel', 'screen', 'dataset', 'datasource'],
        columnList: [
          { field: 'type', label: t('datasource.type') },
          { field: 'creator', label: t('visualization.create_by') },
          { field: 'lastEditor', label: t('work_branch.last_edited_by') },
          { field: 'lastEditTime', label: t('work_branch.last_edit_time'), type: 'time' }
        ]
      },
      recent: {
        url: '/dataVisualization/findRecent',
        busiList: ['panel', 'screen', 'dataset', 'datasource'],
        columnList: [
          { field: 'type', label: t('datasource.type') },
          { field: 'creator', label: t('visualization.create_by') },
          { field: 'lastEditor', label: t('work_branch.last_edited_by') },
          { field: 'lastEditTime', label: t('work_branch.last_edit_time'), type: 'time' }
        ]
      },
      store: {
        url: '/store/query',
        busiList: ['panel', 'screen'],
        columnList: [
          { field: 'type', label: t('datasource.type') },
          { field: 'creator', label: t('visualization.create_by') },
          { field: 'lastEditor', label: t('work_branch.last_edited_by') },
          { field: 'lastEditTime', label: t('work_branch.last_edit_time'), type: 'time' }
        ]
      }
    }
  }
  getColumnList() {
    return this.busiRecordMap[this.busiFlag].columnList
  }
  loadData(param: ShortcutRequest): Promise<IResponse> {
    const url = this.busiRecordMap[this.busiFlag].url
    if (this.busiFlag === 'all') {
      const { page = 1, ...data } = param
      return request.post({ url: `${url}/${page}/50`, data })
    }
    return request.post({ url, data: param })
  }
  setBusiFlag(busiFlag) {
    this.busiFlag = busiFlag
  }
  getBusiList() {
    const all = 'all_types'
    return [all, ...this.busiRecordMap[this.busiFlag].busiList]
  }
}

export const shortcutOption = new ShortcutOption()
