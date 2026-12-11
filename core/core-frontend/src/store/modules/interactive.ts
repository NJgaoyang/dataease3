import { captureAuthScope } from '@/utils/authSessionScope'
import type { QueryRequest } from '@/config/axios/queryScope'
import { defineStore } from 'pinia'
import { store } from '@/store'
import { queryTreeApi, queryBusiTreeApi } from '@/api/visualization/dataVisualization'
import { getDatasetTree } from '@/api/dataset'
import { listDatasources } from '@/api/datasource'
import type { BusiTreeRequest, BusiTreeNode } from '@/models/tree/TreeNode'
import { pathValid } from '@/store/modules/permission'
import { useCache } from '@/hooks/web/useCache'
import { useAppStoreWithOut } from '@/store/modules/app'
const appStore = useAppStoreWithOut()
const { wsCache } = useCache()
export interface InnerInteractive {
  rootManage: boolean
  anyManage: boolean
  treeNodes: BusiTreeNode[]
  leafNodeCount: number
  menuAuth: boolean
}

interface InteractiveState {
  data: Record<number, InnerInteractive>
  generation: number
  catalogGeneration: number
  requestEpochs: Record<number, number>
}

const apiMap = [queryTreeApi, queryTreeApi, getDatasetTree, listDatasources]

const busiFlagMap = ['dashboard', 'dataV', 'dataset', 'datasource']
let sessionCurrent: (() => boolean) | undefined

export const interactiveStore = defineStore('interactive', {
  state: (): InteractiveState => ({
    data: {},
    generation: 0,
    catalogGeneration: 0,
    requestEpochs: {}
  }),
  getters: {
    getPanel(): InnerInteractive {
      return this.data[0]
    },
    getScreen(): InnerInteractive {
      return this.data[1]
    },
    getDataset(): InnerInteractive {
      return this.data[2]
    },
    getDatasource(): InnerInteractive {
      return this.data[3]
    },
    getData(): Record<number, InnerInteractive> {
      return this.data
    }
  },
  actions: {
    bindSession(isCurrent: () => boolean) {
      if (!sessionCurrent?.()) {
        this.clear()
        sessionCurrent = captureAuthScope()
      }
      const scope = sessionCurrent
      const generation = this.generation
      return () => isCurrent() && scope() && generation === this.generation
    },
    async setInteractive(
      param: BusiTreeRequest,
      resParam?: object,
      isCurrent: () => boolean = () => true,
      queryRequest?: QueryRequest
    ) {
      if (!isCurrent()) return
      isCurrent = this.bindSession(isCurrent)
      const flag = busiFlagMap.findIndex(item => item === param.busiFlag)
      if (flag < 0) return
      const epoch = (this.requestEpochs[flag] || 0) + 1
      this.requestEpochs[flag] = epoch
      if (!hasMenuAuth(flag) && !window.DataEaseBi && !appStore.getIsIframe) {
        const tempData: InnerInteractive = {
          rootManage: false,
          anyManage: false,
          treeNodes: [],
          leafNodeCount: 0,
          menuAuth: false
        }
        this.data[flag] = tempData
        if (flag === 0) {
          wsCache.set('panel-weight', {})
        }
        if (flag === 1) {
          wsCache.set('screen-weight', {})
        }
        return queryRequest ? tempData : []
      }
      let res = resParam
      if (!resParam) {
        const method = apiMap[flag]
        res =
          queryRequest && flag < 2 ? await queryTreeApi(param, queryRequest) : await method(param)
      }
      // 请求返回时会话可能已经变化，树节点和权限权重必须一起拒绝过期写入。
      if (!isCurrent() || this.requestEpochs[flag] !== epoch) return
      const result = convertInteractive(res)
      this.data[flag] = result
      if (flag === 0) {
        wsCache.set('panel-weight', convertLocalStorage(this.data[flag]))
      }
      if (flag === 1) {
        wsCache.set('screen-weight', convertLocalStorage(this.data[flag]))
      }
      return queryRequest ? result : res
    },
    async initInteractive(refresh?: boolean, isCurrent: () => boolean = () => true) {
      if (!isCurrent()) return
      isCurrent = this.bindSession(isCurrent)
      if (refresh) {
        await this.loadBusiInteractive(isCurrent)
        return
      }
      const tasks: Promise<unknown>[] = []
      let index = 4
      while (index--) {
        if (!this.data[index] || refresh) {
          const param: BusiTreeRequest = {
            busiFlag: busiFlagMap[index]
          }
          tasks.push(this.setInteractive(param, undefined, isCurrent))
        }
      }
      await Promise.all(tasks)
    },
    async loadBusiInteractive(isCurrent: () => boolean = () => true) {
      if (!isCurrent()) return
      isCurrent = this.bindSession(isCurrent)
      const param = {}
      for (let i = 0; i < busiFlagMap.length; i++) {
        const key = busiFlagMap[i]
        if (window.DataEaseBi || appStore.getIsIframe || hasMenuAuth(i)) {
          param[key] = { busiFlag: key }
        } else {
          // Do not retain cached nodes and weights after a menu grant is removed.
          await this.setInteractive({ busiFlag: key }, undefined, isCurrent)
        }
      }
      if (!isCurrent()) return
      const epochs = new Map<number, number>()
      for (const key of Object.keys(param)) {
        const flag = busiFlagMap.indexOf(key)
        const epoch = (this.requestEpochs[flag] || 0) + 1
        this.requestEpochs[flag] = epoch
        epochs.set(flag, epoch)
      }
      if (!Object.keys(param).length) return
      const data = await queryBusiTreeApi(param)
      if (!isCurrent()) return
      for (const key of Object.keys(param)) {
        const flag = busiFlagMap.indexOf(key)
        if (this.requestEpochs[flag] !== epochs.get(flag)) continue
        await this.setInteractive(
          param[key],
          Array.isArray(data?.[key]) ? data[key] : [],
          isCurrent
        )
      }
    },
    notifyCatalogChanged() {
      this.catalogGeneration++
    },
    clear() {
      this.generation++
      this.data = {}
      this.requestEpochs = {}
      wsCache.set('panel-weight', {})
      wsCache.set('screen-weight', {})
    }
  }
})

export const interactiveStoreWithOut = () => interactiveStore(store)

const convertInteractive = (list): InnerInteractive => {
  const result: InnerInteractive = {
    rootManage: (list?.[0]?.weight || 0) >= 7,
    anyManage: false,
    treeNodes: (list as unknown as BusiTreeNode[]) || [],
    leafNodeCount: 0,
    menuAuth: !!list?.length
  }
  const stack = [...(list || [])]
  let leafNodeCount = 0
  while (stack.length) {
    const node = stack.pop()
    if (!node['leaf'] && node['weight'] >= 7) {
      result.anyManage = true
      // break
    }
    if (node['leaf'] && node['weight']) {
      ++leafNodeCount
    }
    if (node?.children?.length) {
      node.children.forEach(kid => stack.push(kid))
    }
  }
  result.leafNodeCount = leafNodeCount
  return result
}

const hasMenuAuth = (flag: number): boolean => {
  let path = '/panel/index'
  if (flag === 1) {
    path = '/screen/index'
  } else if (flag === 2) {
    path = '/data/dataset'
  } else if (flag === 3) {
    path = '/data/datasource'
  }
  const valid = pathValid(path)
  return valid
}

const convertLocalStorage = (data?: InnerInteractive) => {
  if (!data?.leafNodeCount) {
    return {}
  }
  const result = {}
  const treeNodes = data.treeNodes
  const stack = [...treeNodes]
  while (stack.length) {
    const node = stack.pop()
    if (node.leaf) {
      const { id, weight } = node
      result[id] = weight
    }
    if (node.children?.length) {
      node.children.forEach(kid => stack.push(kid))
    }
  }
  return result
}
