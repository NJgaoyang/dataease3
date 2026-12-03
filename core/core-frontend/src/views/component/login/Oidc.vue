<template>
  <div @click="execute" class="item OIDC">
    <el-icon>
      <Icon name="btn_oidc"><btn_oidc class="svg-icon" /></Icon>
    </el-icon>
    <span class="name">OIDC</span>
  </div>
</template>

<script lang="ts" setup>
import btn_oidc from '@/assets/svg/btn_oidc.svg'
import { Icon } from '@/components/icon-custom'
import { prepareOidcLogin } from '@/utils/oidcLogin'

const emits = defineEmits(['switch-category'])
const execute = () => emits('switch-category', { category: 'oidc', proxy: '/#' })
const toLoginPage = () => prepareOidcLogin().then(url => window.open(url, '_self'))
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
