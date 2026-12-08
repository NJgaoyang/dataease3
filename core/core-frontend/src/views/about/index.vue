<script lang="ts" setup>
import logo from '@/assets/svg/logo.svg'
import aboutBg from '@/assets/img/about-bg.png'
import { ref } from 'vue'
import { buildVersionApi } from '@/api/about'
import { useI18n } from '@/hooks/web/useI18n'
import { useEmitt } from '@/hooks/web/useEmitt'
import { useAppStoreWithOut } from '@/store/modules/app'

const { t } = useI18n()
const appStore = useAppStoreWithOut()
const dialogVisible = ref(false)
const build = ref('')
let versionFlight: Promise<void> | undefined

const loadVersion = () => {
  if (build.value || versionFlight) return
  versionFlight = buildVersionApi()
    .then(res => {
      build.value = res.data
    })
    .catch(() => undefined)
    .finally(() => {
      versionFlight = undefined
    })
}

useEmitt({
  name: 'open-about-dialog',
  callback: () => {
    dialogVisible.value = true
    loadVersion()
  }
})
</script>

<template>
  <el-dialog
    :append-to-body="true"
    :title="t('common.about')"
    width="840px"
    v-model="dialogVisible"
    class="about-dialog"
  >
    <img width="792" height="180" :src="aboutBg" />
    <div class="color-overlay"></div>
    <el-icon class="logo">
      <icon name="logo"><logo class="svg-icon" /></icon>
    </el-icon>
    <div class="content">
      <div class="item">
        <div class="label">{{ t('about.version') }}</div>
        <div class="value">
          {{ appStore.getCommunityEnterprise ? 'DataEase3 · Community+' : t('about.standard') }}
        </div>
      </div>
      <div class="item">
        <div class="label">{{ t('about.version_num') }}</div>
        <div class="value">{{ build || '-' }}</div>
      </div>
    </div>
  </el-dialog>
</template>

<style lang="less">
.about-dialog {
  img {
    border-top-left-radius: 6px;
    border-top-right-radius: 6px;
  }
  .color-overlay {
    position: absolute;
    border-top-left-radius: 6px;
    border-top-right-radius: 6px;
    width: 792px;
    height: 180px;
    top: 64px;
    background-color: #7394f0;
    mix-blend-mode: multiply;
  }
  .logo {
    font-size: 400px;
    position: absolute;
    top: -40px;
    left: 228px;
    color: #fff;
  }

  .content {
    border-radius: 6px;
    border: 1px solid #dee0e3;
    border-top-left-radius: 0;
    border-top-right-radius: 0;
    padding: 24px 40px;
    margin-top: -7px;

    .item {
      font-family: var(--de-custom_font, 'PingFang');
      font-size: 16px;
      font-style: normal;
      font-weight: 400;
      line-height: 24px;
      margin-bottom: 16px;
      display: flex;
      .expired-mark {
        color: red;
      }
      .label {
        color: #646a73;
        width: 300px;
      }

      .value {
        margin-left: 24px;
        max-width: 388px;
      }
    }
  }
}
.lic_rooter {
  flex-direction: row;
  box-sizing: border-box;
  display: flex;
  align-items: center;
  align-content: center;
  width: fit-content;
  justify-content: space-between;
  column-gap: 12px;
}
</style>
