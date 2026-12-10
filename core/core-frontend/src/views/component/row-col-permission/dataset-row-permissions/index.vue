<script lang="ts" setup>
import icon_add_outlined from "@/assets/svg/icon_add_outlined.svg";
import icon_edit_outlined from "@/assets/svg/icon_edit_outlined.svg";
import icon_deleteTrash_outlined from "@/assets/svg/icon_delete-trash_outlined.svg";
import {
  reactive,
  ref,
  nextTick,
  shallowRef,
  computed,
  provide,
  toRefs,
  onBeforeUnmount,
  watch,
} from "vue";
import { GridTable } from "@/components/grid-table";
import { cloneDeep } from "lodash-es";
import { useI18n } from "@/hooks/web/useI18n";
import { ElMessage, ElMessageBox } from "element-plus-secondary";
import type { Action } from "element-plus-secondary";
import request from "@/config/axios";
import { propTypes } from "@/utils/propTypes";
import RowAuth from "./auth-tree/RowAuth.vue";
import { searchVariableApi } from "@/api/variable";
import { sysVariable } from "./auth-tree/FilterFiled.vue";
import { sysParamsIlns } from "./options.js";
import { rowPermissionsSubjectTreeApi } from "@/api/auth";

const rowPermissionList = (page: number, limit: number, datasetId: number) =>
  request.get({
    url:
      "/dataset/rowPermissions/pager/" + datasetId + "/" + page + "/" + limit,
  });

const listFieldByDatasetGroup = (datasetId: string) =>
  request.post({ url: "/datasetField/listByDatasetGroup/" + datasetId });

const saveRowPermission = (data = {}) => {
  return request.post({ url: "/dataset/rowPermissions/save", data });
};

const whiteListUsersForPermissions = (data = {}) => {
  return request.post({ url: "/dataset/rowPermissions/whiteListUsers", data });
};

const deleteRowPermission = (data = {}) => {
  return request.post({ url: "/dataset/rowPermissions/delete", data });
};

interface Pagination {
  currentPage: number;
  pageSize: number;
  total: number;
}

interface User {
  name: string;
  account: string;
  id: string;
  email: string;
}

interface RowForm {
  authTargetType: "role" | "user" | "sysParams";
  authTargetId: string;
  enable: boolean;
  datasetId: string;
  id?: string;
  whiteListUser: any[];
  whiteListRole: any[];
  whiteListDept?: string;
  exportData?: boolean;
}

const { t } = useI18n();
const defaultForm = {
  authTargetId: "",
  authTargetType: "role",
  datasetId: "",
  whiteListUser: [],
  whiteListRole: [],
  whiteListDept: "[]",
  exportData: false,
  enable: true,
  id: "",
};
const paginationConfig = reactive<Pagination>({
  currentPage: 1,
  pageSize: 10,
  total: 0,
});

const rowPermissionForm = reactive<RowForm>(
  cloneDeep({
    enable: false,
    authTargetType: "role",
    whiteListUser: [],
    whiteListRole: [],
    authTargetId: "",
    datasetId: "",
    id: "",
  }),
);

const state = reactive({
  rowList: [],
});

const props = defineProps({
  datasetId: {
    required: false,
    default: 0,
    type: String,
  },
  activeName: propTypes.string.def(""),
});

const { datasetId } = toRefs(props);

const loadingRowPermission = ref(false);
const update_row_permission = ref(false);
const update_row_permission_dialog_title = ref("");
const rowAuth = ref();
const whiteListUsers = shallowRef<User[]>([]);
const whiteListRoles = shallowRef<any[]>([]);
const whiteListUserTree = shallowRef<any[]>([]);
const whiteListRoleTree = shallowRef<any[]>([]);
const sysVariables = shallowRef<sysVariable[]>([]);
const targetObjs = shallowRef<any[]>([]);
const fieldsReady = ref(false);
const variablesReady = ref(false);
const targetsReady = ref(false);
const whitelistReady = ref(false);
const treeReady = ref(false);
const storedPolicyInvalid = ref(false);
let previousTargetType = "";
let pendingTree: { generation: number; tree: any } | undefined;
const loadFailed = ref(false);
let disposed = false;
let dialogGeneration = 0;
let targetGeneration = 0;
let whitelistGeneration = 0;
let fieldGeneration = 0;
let variableGeneration = 0;
let listGeneration = 0;
const permissionsReady = computed(() =>
  fieldsReady.value && treeReady.value && targetsReady.value && whitelistReady.value &&
  !storedPolicyInvalid.value &&
  (rowPermissionForm.authTargetType !== "sysParams" || variablesReady.value) &&
  !loadingRowPermission.value
);
const currentDialog = (generation: number) =>
  !disposed && update_row_permission.value && generation === dialogGeneration &&
  String(rowPermissionForm.datasetId) === String(datasetId.value);
onBeforeUnmount(() => {
  disposed = true;
  dialogGeneration++;
  fieldGeneration++;
  variableGeneration++;
  listGeneration++;
});
const targetObjTreeProps = {
  label: "name",
  value: "id",
  children: "children",
  disabled: "disabled",
};
const emptyTips = computed(() => {
  return (
    t("auth.select") +
    t("common.empty") +
    t(`auth.${rowPermissionForm.authTargetType}`)
  );
});
const datasetTableFiled = ref([]);

const initDatasetTableField = async () => {
  const generation = ++fieldGeneration;
  fieldsReady.value = false;
  loadFailed.value = false;
  datasetTableFiled.value = [];
  try {
    const res = await listFieldByDatasetGroup(datasetId.value);
    if (disposed || generation !== fieldGeneration) return;
    if (!Array.isArray(res.data)) throw new Error("Invalid fields");
    datasetTableFiled.value = res.data;
    fieldsReady.value = true;
  } catch {
    if (!disposed && generation === fieldGeneration) loadFailed.value = true;
  }
};

provide("filedList", datasetTableFiled);
provide("getAuthTargetType", rowPermissionForm);
provide("sys-params-list", sysVariables);

const typeList = ["role", "user", "sysParams"];

const formatter = (_, __, cellValue) => {
  return cellValue ? t(`auth.${cellValue}`) : "-";
};
const formatterWhiteList = (cellValue) => {
  return cellValue && cellValue.length !== 0
    ? cellValue.map((ele) => ele.name).join("、")
    : "-";
};

const initializePendingTree = () => {
  const pending = pendingTree;
  if (!pending || !rowAuth.value || !currentDialog(pending.generation)) return;
  try {
    rowAuth.value.init(pending.tree);
    treeReady.value = true;
    pendingTree = undefined;
  } catch {
    storedPolicyInvalid.value = true;
    pendingTree = undefined;
  }
};
const scheduleTree = (tree) => {
  treeReady.value = false;
  pendingTree = { generation: dialogGeneration, tree };
  nextTick(initializePendingTree);
};
watch(rowAuth, initializePendingTree);

const onAuthTypeChange = () => {
  rowPermissionForm.authTargetId = "";
  rowPermissionForm.whiteListUser = [];
  rowPermissionForm.whiteListRole = [];
  rowPermissionForm.whiteListDept = "[]";
  whiteListUsers.value = [];
  whiteListRoles.value = [];
  const currentType = rowPermissionForm.authTargetType;
  if (currentType !== previousTargetType &&
      [currentType, previousTargetType].includes("sysParams") && !storedPolicyInvalid.value) scheduleTree({});
  previousTargetType = currentType;
  fetchTypeObjsList();
  whiteListUsersList();
};

const changeUserList = () => {
  rowPermissionForm.whiteListUser = [];
  whiteListUsersList();
};

const confirm = () => {
  if (!permissionsReady.value || !currentDialog(dialogGeneration)) return;
  if (rowPermissionForm.authTargetType !== "sysParams" && !rowPermissionForm.authTargetId) {
    ElMessage.error(emptyTips.value);
    return;
  }
  rowAuth.value?.submit();
};

const whiteListUsersList = async () => {
  const generation = dialogGeneration;
  const sequence = ++whitelistGeneration;
  const { authTargetType, authTargetId } = rowPermissionForm;
  whiteListUsers.value = [];
  whitelistReady.value = false;
  if (authTargetType !== "role" || !authTargetId) {
    whitelistReady.value = true;
    return;
  }
  try {
    const res = await whiteListUsersForPermissions({
      authTargetId, section: 1, authTargetType, datasetId: datasetId.value,
    });
    if (currentDialog(generation) && sequence === whitelistGeneration) {
      whiteListUsers.value = res.data || [];
      whitelistReady.value = true;
    }
  } catch {
    // Do not save a form whose existing whitelist could not be verified.
  }
};

const save = async ({ logic, items, errorMessage }) => {
  if (!permissionsReady.value || !currentDialog(dialogGeneration)) return;
  if (rowPermissionForm.authTargetType !== "sysParams" && !rowPermissionForm.authTargetId) return;
  if (errorMessage) {
    ElMessage({ message: errorMessage, type: "error", showClose: true });
    return;
  }
  const generation = dialogGeneration;
  loadingRowPermission.value = true;
  const form = cloneDeep(rowPermissionForm);
  const params = {
    id: form.id || undefined,
    datasetId: form.datasetId,
    authTargetType: form.authTargetType,
    authTargetId: form.authTargetId || undefined,
    enable: form.enable,
    whiteListUser: JSON.stringify(form.whiteListUser || []),
    whiteListRole: JSON.stringify(form.whiteListRole || []),
    whiteListDept: form.whiteListDept || "[]",
    exportData: form.exportData === true,
    expressionTree: JSON.stringify({ items, logic }),
  };
  try {
    await saveRowPermission(params);
    if (!currentDialog(generation)) return;
    ElMessage.success(t("common.save_success"));
    loadingRowPermission.value = false;
    clearData();
    search();
  } catch {
    // Retain the draft if the server rejects the write.
  } finally {
    if (!disposed && generation === dialogGeneration) loadingRowPermission.value = false;
  }
};

const clearData = () => {
  if (loadingRowPermission.value) return;
  dialogGeneration++;
  pendingTree = undefined;
  storedPolicyInvalid.value = false;
  Object.assign(rowPermissionForm, cloneDeep(defaultForm));
  rowAuth.value?.init({});
  treeReady.value = false;
  targetsReady.value = false;
  whitelistReady.value = false;
  update_row_permission.value = false;
};

const normalizeSubjectTree = (tree: any[] = []) => {
  return tree.reduce((result: any[], node: any) => {
    const children = Array.isArray(node.children)
      ? normalizeSubjectTree(node.children)
      : [];

    const shouldRemove = Number(node?.type) === 2 && children.length === 0;
    if (shouldRemove) {
      return result;
    }

    result.push({
      ...node,
      id: String(node.id),
      children,
      disabled: Boolean(node.disabled) || children.length > 0,
    });
    return result;
  }, []);
};

const getSubjectTreeByType = (type: number) => {
  const currentDatasetId = String(rowPermissionForm.datasetId || datasetId.value || "");
  if (!currentDatasetId || currentDatasetId === "0") {
    return Promise.resolve([]);
  }

  return rowPermissionsSubjectTreeApi({
    system: false, datasetId: currentDatasetId, type, lazy: false,
  }).then((res) => normalizeSubjectTree(res.data || []));
};

const fetchTypeObjsList = async () => {
  const generation = dialogGeneration;
  const sequence = ++targetGeneration;
  const type = rowPermissionForm.authTargetType;
  targetsReady.value = false;
  targetObjs.value = [];
  whiteListUserTree.value = [];
  whiteListRoleTree.value = [];
  try {
    if (type === "sysParams") {
      const [roles, users] = await Promise.all([getSubjectTreeByType(1), getSubjectTreeByType(0)]);
      if (!currentDialog(generation) || sequence !== targetGeneration) return;
      whiteListRoleTree.value = roles;
      whiteListUserTree.value = users;
    } else {
      const tree = await getSubjectTreeByType(type === "user" ? 0 : 1);
      if (!currentDialog(generation) || sequence !== targetGeneration) return;
      targetObjs.value = tree;
    }
    targetsReady.value = true;
  } catch {
    // The form remains read-only until authorization targets can be loaded.
  }
};

const search = async () => {
  const generation = ++listGeneration;
  try {
    const res = await rowPermissionList(paginationConfig.currentPage, paginationConfig.pageSize, datasetId.value as unknown as number);
    if (disposed || generation !== listGeneration) return;
    state.rowList = res.data.records;
    paginationConfig.total = res.data.total;
  } catch {
    if (!disposed && generation === listGeneration) {
      state.rowList = [];
      paginationConfig.total = 0;
    }
  }
};

const variableList = async () => {
  const generation = ++variableGeneration;
  variablesReady.value = false;
  try {
    const res = await searchVariableApi({});
    if (disposed || generation !== variableGeneration) return;
    if (!Array.isArray(res.data)) throw new Error("Invalid variables");
    sysVariables.value = [...res.data.map(item => ({
      label: item.name, value: "${" + item.id + "}", type: item.type,
    })), ...sysParamsIlns];
    variablesReady.value = true;
  } catch {
    if (!disposed && generation === variableGeneration) sysVariables.value = [...sysParamsIlns];
  }
};

variableList();
search();
initDatasetTableField();

const create = (rowPermissionObj) => {
  if (!fieldsReady.value || disposed || loadingRowPermission.value) return;
  dialogGeneration++;
  pendingTree = undefined;
  storedPolicyInvalid.value = false;
  treeReady.value = false;
  targetsReady.value = false;
  whitelistReady.value = false;
  Object.assign(rowPermissionForm, cloneDeep(defaultForm));
  rowPermissionForm.datasetId = datasetId.value;
  update_row_permission.value = true;
  let tree = {};
  if (!rowPermissionObj) {
    update_row_permission_dialog_title.value = t("dataset.row_permission.add");
  } else {
    update_row_permission_dialog_title.value = t("dataset.row_permission.edit");
    try {
      if (String(rowPermissionObj.datasetId) !== String(datasetId.value)) throw new Error("Wrong dataset");
      listRowPermissions(rowPermissionObj);
      tree = rowPermissionObj.tree || JSON.parse(rowPermissionObj.expressionTree);
      if (!tree || !Array.isArray(tree.items)) throw new Error("Invalid stored row policy");
    } catch {
      // Existing restrictions must not be overwritten by an empty tree.
      storedPolicyInvalid.value = true;
      return;
    }
  }
  previousTargetType = rowPermissionForm.authTargetType;
  scheduleTree(tree);
  fetchTypeObjsList();
  whiteListUsersList();
};

const deleteRow = (row) => {
  ElMessageBox.confirm(t("data_set.the_row_permissions"), {
    confirmButtonText: t("dataset.confirm"),
    cancelButtonText: t("dataset.cancel"),
    confirmButtonType: "danger",
    type: "warning",
    autofocus: false,
    showClose: false,
    callback: (action: Action) => {
      if (action === "confirm") {
        deleteRowPermission(row).then(() => {
          ElMessage({
            message: t("dataset.delete_success"),
            type: "success",
            showClose: true,
          });
          search();
        });
      }
    },
  });
};

const listRowPermissions = (row) => {
  const {
    whiteListUser, whiteListRole, whiteListDept, enable = false, id = "",
    authTargetId, authTargetType, datasetId, exportData = false,
  } = row;
  Object.assign(rowPermissionForm, {
    authTargetId: authTargetId ? String(authTargetId) : "",
    authTargetType: String(authTargetType).toLowerCase() === "sysparams" ? "sysParams" : authTargetType,
    datasetId, id, enable, exportData,
    whiteListUser: (JSON.parse(whiteListUser || "[]") || []).map(String),
    whiteListRole: (JSON.parse(whiteListRole || "[]") || []).map(String),
    whiteListDept: whiteListDept || "[]",
  });
};

const handleSizeChange = (pageSize: number) => {
  paginationConfig.currentPage = 1;
  paginationConfig.pageSize = pageSize;
  search();
};
const handleCurrentChange = (currentPage: number) => {
  paginationConfig.currentPage = currentPage;
  search();
};
</script>

<template>
  <el-button
    v-if="props.activeName === 'row'"
    class="add-row-column"
    secondary
    :disabled="!fieldsReady"
    @click="create(null)"
  >
    <template #icon>
      <Icon name="icon_add_outlined"
        ><icon_add_outlined class="svg-icon"
      /></Icon>
    </template>
    {{ t("common.add") }}
  </el-button>
  <el-button v-if="loadFailed" text @click="initDatasetTableField">
    {{ t("common.refresh") }}
  </el-button>
  <GridTable
    v-if="props.activeName === 'row'"
    @size-change="handleSizeChange"
    @current-change="handleCurrentChange"
    :pagination="paginationConfig"
    :table-data="state.rowList"
  >
    <el-table-column
      :formatter="formatter"
      prop="authTargetType"
      :label="t('dataset.row_permission.type')"
    >
    </el-table-column>
    <el-table-column
      prop="authTargetName"
      :label="t('deDataset.restricted_objects')"
    >
    </el-table-column>
    <el-table-column prop="whiteListUsers" :label="t('auth.white_list')">
      <template #default="{ row }">
        {{
          formatterWhiteList([
            ...(row.whiteListUsers || []),
            ...(row.whiteListRoles || []),
          ])
        }}
      </template>
    </el-table-column>
    <el-table-column
      :label="t('commons.operating')"
      fixed="right"
      key="__operation"
      width="130"
    >
      <template #default="scope">
        <el-button :disabled="!fieldsReady" @click="create(scope.row)" text>
          <template #icon>
            <Icon name="icon_edit_outlined"
              ><icon_edit_outlined class="svg-icon"
            /></Icon> </template
        ></el-button>

        <el-button @click="deleteRow(scope.row)" text>
          <template #icon>
            <Icon name="icon_delete-trash_outlined"
              ><icon_deleteTrash_outlined class="svg-icon"
            /></Icon>
          </template>
        </el-button>
      </template>
    </el-table-column>
  </GridTable>
  <el-drawer
    :title="update_row_permission_dialog_title"
    modal-class="row-column-permissions"
    :wrapperClosable="false"
    :size="896"
    v-loading="loadingRowPermission"
    v-model="update_row_permission"
    direction="rtl"
    :before-close="clearData"
  >
    <div class="title-form_primary between">
      <span>{{ t("auth.row_permission") }}</span>
      <el-switch
        v-model="rowPermissionForm.enable"
        inactive-color="#BBBFC4"
        :inactive-text="t('auth.enable_row')"
      >
      </el-switch>
    </div>
    <div class="auth-type">
      <p class="type">{{ t("dataset.type") }}</p>
      <el-radio
        v-model="rowPermissionForm.authTargetType"
        @change="onAuthTypeChange"
        v-for="ele in typeList"
        :key="ele"
        :label="ele"
        >{{ t(`auth.${ele}`) }}</el-radio
      >
      <el-tree-select
        v-if="rowPermissionForm.authTargetType !== 'sysParams'"
        class="target-objs"
        :placeholder="emptyTips"
        @change="changeUserList"
        v-model="rowPermissionForm.authTargetId"
        :props="targetObjTreeProps"
        clearable
        check-strictly
        filterable
        node-key="id"
        :data="targetObjs"
      >
      </el-tree-select>
      <p class="type">{{ t("auth.set_rules") }}</p>
    </div>
    <div class="relation-tree-container">
      <RowAuth ref="rowAuth" @save="save"></RowAuth>
    </div>
    <template v-if="rowPermissionForm.authTargetType !== 'user'">
      <div class="title-form_primary m16">
        <span>{{ t("auth.white_list") }}</span>
        <span class="explain">{{ t("auth.white_user_not") }}</span>
      </div>
      <div>
        <el-tree-select
          v-if="rowPermissionForm.authTargetType === 'sysParams'"
          class="white-list"
          v-model="rowPermissionForm.whiteListUser"
          :placeholder="t('user.select_users')"
          :props="targetObjTreeProps"
          :data="whiteListUserTree"
          multiple
          show-checkbox
          check-strictly
          filterable
          clearable
          node-key="id"
        >
        </el-tree-select>
        <el-select
          v-else
          popper-class="role-add-name"
          multiple
          filterable
          clearable
          class="white-list"
          v-model="rowPermissionForm.whiteListUser"
          :placeholder="t('user.select_users')"
        >
          <el-option
            v-for="item in whiteListUsers"
            :key="item.id"
            :label="`${item.name}（${item.account}）`"
            :value="item.id"
          >
            <p class="name">{{ `${item.name}（${item.account}）` }}</p>
          </el-option>
        </el-select>
      </div>
      <div v-if="rowPermissionForm.authTargetType === 'sysParams'">
        <el-tree-select
          multiple
          show-checkbox
          check-strictly
          filterable
          clearable
          class="white-list"
          style="margin-top: 16px"
          v-model="rowPermissionForm.whiteListRole"
          :props="targetObjTreeProps"
          :data="whiteListRoleTree"
          node-key="id"
          :placeholder="`${t('auth.select') + t('common.empty') + t('auth.role')}`"
        >
        </el-tree-select>
      </div>
    </template>

    <el-alert v-if="storedPolicyInvalid" type="warning" :closable="false" :title="t('auth.permission_load_failed')" />
    <template #footer>
      <el-button secondary :disabled="loadingRowPermission" @click="clearData">{{
        t("dataset.cancel")
      }}</el-button>
      <el-button type="primary" :disabled="!permissionsReady" :loading="loadingRowPermission" @click="confirm">{{
        t("dataset.confirm")
      }}</el-button>
    </template>
  </el-drawer>
</template>

<style lang="less" scoped>
.row-column-permissions {
  .explain {
    font-size: 12px;
    font-weight: 400;
    line-height: 20px;
    margin-left: 8px;
    color: #646a73;
  }

  .m16 {
    margin: 34px 0 16px 0;
  }

  .white-list {
    width: 100%;
    :deep(.ed-select-tags-wrapper) {
      .ed-tag {
        vertical-align: middle;
      }
    }
  }

  .auth-type {
    width: 100%;

    .ed-radio {
      height: 22px;
    }

    .type {
      margin: 8px 0 8px 0;
      font-family: var(--de-custom_font, "PingFang");
      font-size: 14px;
      font-weight: 400;
      color: #1f2329;
    }

    .target-objs {
      width: 100%;
      margin: 11px 0 8px 0;
    }
  }

  .between {
    display: flex;
    align-items: center;
    justify-content: space-between;
  }

  .relation-tree-container {
    border: 1px solid #e2e4e7;
    border-radius: 4px;
    max-height: 60vh;
    padding: 16px;
    overflow-x: auto;
  }
}
.role-add-name {
  .ed-select-dropdown__item {
    p {
      margin: 0;
      height: 100%;
      font-family: var(--de-custom_font, "PingFang");
      font-weight: 400;
    }

    .name {
      font-size: 14px;
      line-height: 32px;
      color: #1f2329;
    }

    .email {
      font-size: 12px;
      line-height: 20px;
      color: #8f959e;
    }
  }
}
</style>

<style lang="less">
.row-column-permissions {
  .ed-switch__label.is-active {
    color: #1f2329 !important;
  }
}
</style>
