<script lang="ts" setup>
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus-secondary'
import GridTable from '@/components/grid-table/src/GridTable.vue'
import { formatDate } from '@/utils/DateUtil'
import { useI18n } from '@/hooks/web/useI18n'
import { sessionPageApi, revokeSessionApi } from '@/api/enterprise/session'

const { t } = useI18n()
const loading = ref(false)
const state = reactive({
  rows: [] as any[],
  pagination: { currentPage: 1, pageSize: 10, total: 0 }
})

const load = async () => {
  loading.value = true
  try {
    const res = await sessionPageApi(state.pagination.currentPage, state.pagination.pageSize)
    state.rows = res.data?.records || []
    state.pagination.total = res.data?.total || 0
  } finally {
    loading.value = false
  }
}

const pageChange = (page: number) => {
  state.pagination.currentPage = page
  load()
}

const sizeChange = (size: number) => {
  state.pagination.pageSize = size
  state.pagination.currentPage = 1
  load()
}

const displayTime = (value?: number) => (value ? formatDate(new Date(value)) : '-')

const revoke = (row: any) => {
  ElMessageBox.confirm('确定要强制下线该会话吗？', {
    confirmButtonType: 'danger',
    confirmButtonText: t('common.sure'),
    cancelButtonText: t('common.cancel'),
    type: 'warning',
    showClose: false
  })
    .then(async () => {
      await revokeSessionApi(row.id)
      ElMessage.success(t('common.save_success'))
      await load()
    })
    .catch(() => undefined)
}

onMounted(load)
</script>

<template>
  <div class="session-page">
    <div class="session-header">
      <div class="title">在线会话</div>
      <el-button @click="load">{{ t('commons.refresh') }}</el-button>
    </div>
    <GridTable
      :table-data="state.rows"
      :pagination="state.pagination"
      :loading="loading"
      @current-change="pageChange"
      @size-change="sizeChange"
    >
      <el-table-column
        prop="userName"
        :label="t('operate_log.user')"
        width="160"
        show-overflow-tooltip
      />
      <el-table-column prop="remoteIp" :label="t('operate_log.ip')" width="160" />
      <el-table-column prop="userAgent" label="客户端" min-width="280" show-overflow-tooltip />
      <el-table-column label="登录时间" width="180">
        <template #default="{ row }">{{ displayTime(row.createdAt) }}</template>
      </el-table-column>
      <el-table-column label="过期时间" width="180">
        <template #default="{ row }">{{ displayTime(row.expiresAt) }}</template>
      </el-table-column>
      <el-table-column label="状态" width="100">
        <template #default="{ row }">{{ row.revokedAt ? '已下线' : '在线' }}</template>
      </el-table-column>
      <el-table-column :label="t('common.operate')" width="120" fixed="right">
        <template #default="{ row }">
          <el-button link type="danger" :disabled="!!row.revokedAt" @click="revoke(row)">
            强制下线
          </el-button>
        </template>
      </el-table-column>
    </GridTable>
  </div>
</template>

<style lang="less" scoped>
.session-page {
  height: calc(100% - 9px);
  margin-top: 8px;
  padding: 24px;
  box-sizing: border-box;
  background: var(--ContentBG, #fff);
  border-radius: 12px;

  .session-header {
    display: flex;
    align-items: center;
    justify-content: space-between;
    margin-bottom: 16px;
  }

  .title {
    font-size: 16px;
    font-weight: 500;
  }
}
</style>
