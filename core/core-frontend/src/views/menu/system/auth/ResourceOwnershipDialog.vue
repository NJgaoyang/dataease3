<script setup lang="ts">
import { ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus-secondary'
import request from '@/config/axios'
type Owner={id:string;name:string;account:string}
type Details={resourceId:string;resourceName:string;organizationId:string;owner?:Owner}
const visible=ref(false)
const loading=ref(false)
const saving=ref(false)
const details=ref<Details>()
const candidates=ref<Owner[]>([])
const target=ref('')
const resourceType=ref('')
const resourceId=ref('')
let seq=0
let searchSeq=0
async function open(type:string,id:string){
  const current=++seq
  resourceType.value=type;resourceId.value=id;details.value=undefined
  target.value='';candidates.value=[];visible.value=true;loading.value=true
  try{
    const res=await request.get({url:'/community/resource-ownership',params:{type,id}})
    if(current!==seq)return
    details.value=res.data
    await search('')
  }finally{if(current===seq)loading.value=false}
}
async function search(keyword:string){
  const current=++searchSeq
  const res=await request.get({url:'/community/resource-ownership/candidates',params:{type:resourceType.value,id:resourceId.value,keyword}})
  if(current===searchSeq)candidates.value=res.data||[]
}
async function save(){
  if(!details.value||!target.value||saving.value)return
  const info=details.value
  await ElMessageBox.confirm('转移后原所有者不再拥有隐式所有者权限，显式授权及组织归属不变。确认转移？','确认资源转移',{type:'warning'})
  saving.value=true
  try{
    await request.post({url:'/community/resource-ownership/transfer',data:{type:resourceType.value,resourceId:info.resourceId,expectedOwnerId:info.owner?.id??null,newOwnerId:target.value}})
    ElMessage.success('资源所有者已转移，请刷新权限列表');visible.value=false
  }finally{saving.value=false}
}
defineExpose({open})
</script>
<template>
  <el-dialog v-model="visible" title="转移资源所有者" width="560px" :close-on-click-modal="false">
    <div v-loading="loading">
      <el-alert type="warning" :closable="false" title="仅允许在资源当前所属组织内转移。不会迁移数据源、数据集或报表，也不会递归变更子资源。" />
      <el-form v-if="details" label-width="110px" style="margin-top:20px">
        <el-form-item label="资源">{{details.resourceName}}</el-form-item>
        <el-form-item label="当前所有者">{{details.owner?.name||'未分配'}}</el-form-item>
        <el-form-item label="新所有者">
          <el-select v-model="target" filterable remote :remote-method="search" placeholder="搜索同组织用户" style="width:100%">
            <el-option v-for="u in candidates" :key="u.id" :value="u.id" :label="u.name+' ('+u.account+')'" />
          </el-select>
        </el-form-item>
      </el-form>
    </div>
    <template #footer><el-button @click="visible=false">取消</el-button><el-button type="primary" :loading="saving" :disabled="!details||!target||loading" @click="save">确认转移</el-button></template>
  </el-dialog>
</template>
