<template>
  <el-dialog
    v-model="dialogVisible"
    :show-close="true"
    :close-on-click-modal="false"
    :title="title"
    @close="closeHandler"
    width="600"
  >
    <div class="threshold-reci-container">
      <el-form
        ref="thresholdReciForm"
        class="threshold-form"
        :model="formState"
        :rules="reciRules"
        label-width="180px"
        label-position="top"
        :scroll-to-error="true"
      >
        <el-form-item :label="t('threshold.notification_method')" prop="reciFlagList">
          <el-checkbox-group v-model="formState.reciFlagList">
            <el-checkbox
              v-for="item in platformOptions"
              :key="item.value"
              :label="item.value"
            >
              {{ item.name }}
            </el-checkbox>
          </el-checkbox-group>
        </el-form-item>

        <el-form-item :label="t('threshold.recipient')">
          <reci-select ref="reciSelector" v-model="reciVal" />
        </el-form-item>

        <el-form-item :label="t('threshold.notification_email')" prop="emailList">
          <el-select
            v-model="formState.emailList"
            multiple
            filterable
            allow-create
            default-first-option
            :reserve-keyword="false"
            :placeholder="t('threshold.please_enter_email')"
            popper-class="reci-custom-email-popper"
            class="reci-custom-email-select"
          >
          </el-select>
        </el-form-item>

      </el-form>
      
    </div>
    <div class="reci-dialog-footer">
      <el-button secondary @click="closeHandler">{{ t('chart.cancel') }}</el-button>
      <el-button type="primary" @click="saveHandler">{{ t('common.sure') }}</el-button>
    </div>
  </el-dialog>
</template>

<script lang="ts" setup>
import { ref } from 'vue'
import { useI18n } from "@/hooks/web/useI18n";
import {
  reciRules,
  platformOptions,
} from "./FormPage";
import { ElMessage } from "element-plus-secondary";
import { thresholdBatchReciApi } from "../api";
import ReciSelect from '../../reci-select/index.vue'

const { t } = useI18n();
const title = ref(t('threshold.recipient_setting'));
const dialogVisible = ref(false);
const chartIdList = ref([] as string[]);

const thresholdReciForm = ref(null);
const reciVal = ref([] as string[]);
const reciSelector = ref()

const defaultFormData = ref({
  reciFlagList: [1],
  uidList: [] as string[],
  ridList: [] as string[],
  emailList: [],
  larkGroupList: [],
  larksuiteGroupList: [],
  webhookList: [] as string[]
});
const formState = ref({
  ...defaultFormData.value,
});

// method area
const init = (idList: string[]) => {
  chartIdList.value = [...idList];
  dialogVisible.value = true;
};

const closeHandler = () => {
  chartIdList.value = [];
  formState.value = Object.assign(formState.value, defaultFormData.value);
  reciVal.value = []
  dialogVisible.value = false;
};

const validateReciFlag = () => {
  return !reciVal.value?.length || formState.value.reciFlagList?.length
}
const validateCur = () => {
  const valid =
    reciVal.value?.length ||
    formState.value.emailList?.length;
  if (valid && validateReciFlag()) {
    return true
  }
  ElMessage.error(t('threshold.notification_methods_cannot_be_empty'));
  return false;
};
const getFormData = async () => {
  if (!validateCur()) {
    return;
  }
  const p = new Promise((r, e) => {
    thresholdReciForm?.value?.validate((valid) => {
      r(valid && formatReci2Data());
    });
  });

  return await p;
};

const formatReci2Data = () => {
  const tempUidList = [] as string[];
  const tempRidList = [] as string[];
  reciVal.value.forEach((id) => {
    if (id.startsWith("0")) {
      tempRidList.push(id.substring(1));
    } else {
      tempUidList.push(id.substring(1));
    }
  });
  formState.value.uidList = [...tempUidList];
  formState.value.ridList = [...tempRidList];
  formState.value.reciFlagList = (formState.value.reciFlagList || []).filter(flag => flag === 1);
  formState.value.larkGroupList = [];
  formState.value.larksuiteGroupList = [];
  formState.value.webhookList = [];
  return formState.value;
};
const saveHandler = async () => {
  const fdata = await getFormData();
  if (fdata) {
    fdata["idList"] = chartIdList.value;
    thresholdBatchReciApi(fdata).then(() => {
      ElMessage.success(t("commons.save_success"));
      closeHandler();
    });
  }
};
defineExpose({ init });
</script>

<style lang="less" scoped>
.threshold-reci-container {
  width: 100%;
  height: auto;
  .threshold-form {
    padding-bottom: 8px;
    .ed-form-item {
      margin-bottom: 16px;
    }
    .is-error {
      margin-bottom: 40px !important;
    }
    :deep(.disabled-platform-option) {
      display: none;
    }
  }
}
.reci-dialog-footer {
  display: flex;
  align-items: center;
  justify-content: end;
}
.reci-custom-email-select {
  width: 100%;
  :deep(.ed-input__suffix) {
    display: none;
  }
  :deep(.ed-select-tags-wrapper) {
    display: flex;
    flex-wrap: wrap;
    grid-row-gap: 4px;
  }
  :deep(.ed-tag) {
    margin: 0px 4px 0 0;
  }
}

.custom-option {
  font-size: 14px;
  display: flex;
  align-items: center;
}
.view-type-icon {
  color: var(--ed-color-primary);
  width: 22px;
  height: 16px;
}

.reci-custom-email-select {
  width: 100%;
  :deep(.ed-input__suffix) {
    display: none;
  }
  :deep(.ed-select-tags-wrapper) {
    display: flex;
    flex-wrap: wrap;
    grid-row-gap: 4px;
  }
  :deep(.ed-tag) {
    margin: 0px 4px 0 0;
  }
}
.ed-select__tags {
  .ed-select-tags-wrapper {
    display: flex;
    flex-wrap: wrap;
    grid-row-gap: 4px;
  }
  :deep(.ed-tag) {
    margin: 0px 4px 0 0;
  }
}
</style>
