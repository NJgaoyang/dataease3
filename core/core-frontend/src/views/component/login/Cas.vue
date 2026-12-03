<template>
  <div @click="execute" class="item CAS">
    <el-icon>
      <Icon name="logo_cas"><logo_cas class="svg-icon" /></Icon>
    </el-icon>
    <span class="name">CAS</span>
  </div>
</template>

<script lang="ts" setup>
import logo_cas from '@/assets/svg/logo_cas.svg'
import { Icon } from '@/components/icon-custom'
import { prepareCasLogin } from '@/utils/casLogin'

const emits = defineEmits(['switch-category'])
const execute = () => emits('switch-category', { category: 'cas', proxy: '/#' })
const toLoginPage = () => prepareCasLogin().then(url => window.open(url, '_self'))
defineExpose({ toLoginPage })
</script>

<style lang="less" scoped>
.item {
  width: 32px;
  cursor: pointer;
  .ed-icon { font-size: 32px; border: 1px solid #dee0e3; border-radius: 50%; }
  display: flex;
  align-items: center;
  flex-direction: column;
  justify-content: space-between;
  .name { margin-top: 8px; color: #000; text-align: center; font-size: 12px; line-height: 20px; display: none; }
}
</style>
