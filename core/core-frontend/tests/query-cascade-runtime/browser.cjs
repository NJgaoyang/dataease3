const { test, expect } = module.require(process.env.PLAYWRIGHT_TEST_MODULE || '@playwright/test')
const fs = module.require('node:fs/promises')
const path = module.require('node:path')
const os = module.require('node:os')
const { pathToFileURL } = module.require('node:url')
const frontend = path.resolve(__dirname, '../..')
let server, dir

test.beforeAll(async () => {
  dir = await fs.realpath(await fs.mkdtemp(path.join(os.tmpdir(), 'dataease-cascade-browser-')))
  // Freeze sources for the entire run so concurrent workspace edits cannot change the tested variant.
  const snapshots = new Map()
  for (const name of ['Component.vue', 'Select.vue', 'cascade-utils.ts']) {
    const filename = path.join(frontend, 'src/custom-component/v-query', name)
    let source = await fs.readFile(filename, 'utf8')
    if (process.env.CASCADE_VARIANT === 'combined' && !source.includes('cascadeResetState')) {
      if (name === 'Component.vue') {
        source = source.replace(
          "import { getKeyList, reRenderAll } from '@/custom-component/v-query/QueryUtils'",
          "import { getKeyList, reRenderAll } from '@/custom-component/v-query/QueryUtils'\nimport { cascadeResetState } from '@/custom-component/v-query/cascade-utils'"
        )
        source = source.replace(
          'element.value.propValue = cloneDeep(oldList)',
          'element.value.propValue = cloneDeep(oldList)\n    cascadeResetState.value = true'
        )
        source = source.replace(
          '    !componentWithSure.value && queryData()\n  })\n}\n\nconst clearData',
          '    cascadeResetState.value = false\n    !componentWithSure.value && queryData()\n  })\n}\n\nconst clearData'
        )
      } else if (name === 'Select.vue') {
        source = source.replace(
          "isEmptyCascadeValue } from './cascade-utils'",
          "isEmptyCascadeValue, cascadeResetState } from './cascade-utils'"
        )
        source = source.replace(
          '  if (isCascadeParentCleared(cascade.value, config.value.id, props.isConfig)) {',
          '  const parentCleared = isCascadeParentCleared(cascade.value, config.value.id, props.isConfig)\n  if (!cascadeResetState.value || parentCleared) {'
        )
      } else {
        source += '\nexport const cascadeResetState = { value: false }\n'
      }
    }
    snapshots.set(filename, source)
    await fs.writeFile(path.join(dir, name + '.snapshot'), source)
  }
  const files = {
    'index.html':
      '<meta name="viewport" content="width=device-width,initial-scale=1"><div id="app"></div><script type="module" src="/main.ts"></script>',
    'images.ts': 'export const imgUrlTrans = value => value',
    'Empty.vue': '<template><span /></template>',
    'store.ts': `import { createPinia, defineStore } from 'pinia';
export const pinia=createPinia(); const useStore=defineStore('fixture',{state:()=>({curComponent:{id:''},canvasViewInfo:{},mobileInPc:false,firstLoadMap:[],editMode:'preview',dvInfo:{type:'dataV'},componentData:[],componentDataMultiply:[],canvasStyleData:{popupAvailable:true}}),actions:{setFirstLoadMap(v){this.firstLoadMap=v}}}); export const dvMainStoreWithOut=()=>useStore(pinia)`,
    'bridge.ts': `import {ref} from 'vue'; export const useI18n=()=>({t:k=>new URLSearchParams(location.search).has('layout')?({'commons.adv_search.search':'查询','commons.clear':'清空','commons.adv_search.reset':'重置'}[k]||k):k}); export const snapshotStoreWithOut=()=>({recordSnapshotCache(){}});export const isMobile=()=>false;export const isISOMobile=()=>false;export const mixColor=()=>'';export const colorStringToHex=v=>v;export const getCSSVariable=()=> '#3370ff';export const comInfo=()=>({datasetFieldList:ref([{id:'rich',tableId:'ds',title:'rich'},{id:'parent-chart',tableId:'ds',title:'parent-chart'},...(location.search.includes('sharedTabs')?[{id:'third',tableId:'ds'}]:[])])});export const infoFormat=v=>v;export {splitConditionValues} from '@/custom-component/v-query/condition-utils';`,
    'api.ts': `export const enumValueObj=async(data,signal)=>{const r=await fetch('/fixture/enum',{method:'POST',headers:{'content-type':'application/json'},body:JSON.stringify(data),signal});return r.json()};export const getEnumValue=async(data,signal)=>{const r=await fetch('/fixture/auto',{method:'POST',headers:{'content-type':'application/json'},body:JSON.stringify(data),signal});return r.json()};`,
    'main.ts': `import {createApp,reactive,ref,h,onBeforeUnmount} from 'vue';
import ElementPlus from 'element-plus-secondary'; import 'element-plus-secondary/dist/index.css';
import Query from '@/custom-component/v-query/Component.vue';
import Drawer from '@/views/mobile/panel/MobileFilterDrawer.vue';
import {mobileFilterLayout,withMobileReportFilters} from '@/utils/mobileReportLayout';
import { useQueryRows } from '@/custom-component/v-query/query-row';
import { getComponentBackgroundStyle } from '@/utils/backgroundStyleUtils';
import {pinia,dvMainStoreWithOut} from './store'; import {useEmitt} from '@/hooks/web/useEmitt';import {useFilter} from '@/hooks/web/useFilter';
const params=new URLSearchParams(location.search); const multiple=params.has('multiple'),withButton=params.has('button'),defaults=params.has('defaults');
const make=(id,name)=>({id,name,dataset:{id:'ds'},field:{id},displayId:id,displayType:'0',displayFormat:params.has('dropdown')?0:1,visible:true,optionValueSource:1,multiple:id==='person'&&multiple,defaultValueCheck:defaults,defaultValue:defaults?(id==='dept'?'部门A':id==='person'?(multiple?['人员甲']:'人员甲'):'项目一'):undefined,defaultMapValue:defaults?[id==='dept'?'部门A':id==='person'?'人员甲':'项目一']:[],mapValue:[],checkedFields:['rich'],checkedFieldsMap:{rich:id},parameters:[],queryConditionWidth:230,sort:'asc'});
const conditions=[make('dept','部门'),make('person','人员'),make('project','项目')];
if(params.has('layout')){
 const count=Number(params.get('count')||3);
 for(let i=3;i<count;i++)conditions.push({...make('extra'+i,'筛选项'+i),optionValueSource:0,valueSource:[]});
 conditions.splice(count);
 if(params.has('mixed')){
  Object.assign(conditions[1],{displayType:'7',name:'日期范围',timeGranularity:'date',timeGranularityMultiple:'daterange',timeRange:{intervalType:'none'},optionValueSource:0});
  Object.assign(conditions[2],{displayType:'22',name:'金额范围',optionValueSource:0,defaultNumValueStart:0,defaultNumValueEnd:100});
  if(count>3)Object.assign(conditions[3],{displayType:'8',name:'备注',conditionType:1,conditionValueOperatorF:'eq',conditionValueOperatorS:'like',defaultConditionValueOperatorF:'eq',defaultConditionValueOperatorS:'like',optionValueSource:0});
 }
}
if(params.has('sorttest')){
 const source=Number(params.get('source')||0);
 Object.assign(conditions[0],{optionValueSource:source,displayType:'2',sort:'desc',optionOrder:'desc',valueSource:['2','10','1','-2'],sortList:['2','1']});
}
window.setFilterOrder=order=>{element.propValue[0].optionOrder=order;element.propValue[0].sort=order};
if(params.has('split')) for(const c of conditions.filter(c=>c.id!=='person')){c.checkedFields=['parent-chart'];c.checkedFieldsMap={'parent-chart':c.id}}
const element=reactive({id:'query',component:'VQuery',innerType:'VQuery',propValue:conditions,cascade:[conditions.map(c=>({datasetId:'ds--'+c.id+'--'+c.id,selectValue:c.defaultMapValue}))]});
const view=reactive({customStyle:{component:{btnList:params.has('layout')?(params.has('noactions')?[]:params.has('allactions')?['reset','clear','sure']:['sure']):withButton?['reset','clear','sure']:['reset','clear'],queryConditionWidth:230,labelShow:!params.has('nolabel'),layout:params.has('layout')&&!params.has('vertical')?'horizontal':'vertical',queryConditionHeight:Number(params.get('height')||32),queryConditionSpacing:16,titleShow:params.has('title'),title:params.has('title')?'筛选条件':''}}});
window.setFilterVisibility=(index,visible)=>{element.propValue[index].visible=visible};
window.setFilterButtons=buttons=>{view.customStyle.component.btnList=buttons};
const store=dvMainStoreWithOut();store.componentData=[element];
if(params.has('drawer')){
 store.dvInfo.type='dashboard';store.mobileInPc=true;store.inMobile=true;
 Object.assign(element,{y:1,sizeY:3});
 if(params.has('sharedTabs')){
  const ids=['rich','parent-chart','third'];
  const tabs=reactive({component:'DeTabs',innerType:'DeTabs',id:'tabs',inMobile:true,editableTabsValue:'rich',
   propValue:ids.map((id,i)=>({name:id,title:'新建Tab'+(i+1),componentData:[{component:'UserView',id,isShow:true}]}))});
  Object.assign(element,{inMobile:false,isShow:true,cascade:[]});
  Object.assign(conditions[0],{name:'城市'});
  Object.assign(conditions[1],{name:'日期',displayType:'7',timeGranularity:'date',timeGranularityMultiple:'daterange',timeRange:{intervalType:'none'},optionValueSource:0});
  for(const field of conditions){
   field.checkedFields=ids.slice();
   field.checkedFieldsMap=Object.fromEntries(ids.map(id=>[id,field.id]));
  }
  const payload=window.previewPayload([element,tabs]);
  store.componentData=withMobileReportFilters(payload.componentData,payload.previewQueries,payload.canvasViewInfo);
  window.switchTab=name=>{store.componentData[0].editableTabsValue=name;return useFilter(name,false,'preview').filter};
 }
 if(params.has('tabs')){
  const tabs=reactive({component:'DeTabs',innerType:'DeTabs',editableTabsValue:'first',propValue:[
   {name:'first',componentData:[element]},
   {name:'second',componentData:[{...element,id:'other',propValue:[make('dept','另一个部门')]}]},
   {name:'empty',componentData:[]}
  ]});
  store.componentData=[tabs];
  window.switchTab=name=>{tabs.editableTabsValue=name};
 }
}
const Card = {setup(){
  const scale=Number(params.get('scale')||1)
  Object.assign(element,{y:1,sizeY:3,commonBackground:{innerPadding:{mode:'uniform',top:12}}})
  const below={id:'chart',component:'UserView',y:4,sizeY:5}
  const neighbor={id:'neighbor',component:'UserView',y:1,sizeY:3}
  const items=()=>params.has('shared')?[element,neighbor,below]:[element,below]
  const fit=useQueryRows(items,()=>24,()=>5)
  window.setPadding=padding=>{element.commonBackground.innerPadding=padding}
  window.setRows=rows=>{element.sizeY=rows;below.y=rows+1}
  const position=item=>({position:'absolute',width:'100%',boxSizing:'border-box',padding:'5px',
    ...fit(item,{height:item.sizeY*24+'px',top:(item.y-1)*24+'px'})})
  return ()=>h('section',{style:{position:'relative',height:'500px'}},[
    h('div',{style:position(element)},[
      h('div',{id:'card',style:{height:'100%',boxSizing:'border-box',...getComponentBackgroundStyle(element.commonBackground,{scale})}},
        [h(Query,{element,view,scale,showPosition:params.has('edit')?'edit':'preview'})])]),
    h('div',{style:position(below)},[h('div',{id:'below'},'chart')])
  ])
}};
createApp({setup(){const result=ref('等待查询'),count=ref(0),last=ref([]);let generation=0;const emitter=useEmitt().emitter;const query=async()=>{const version=++generation;const {filter}=useFilter('rich',false,'preview');last.value=filter;count.value++;const r=await fetch('/fixture/chart',{method:'POST',headers:{'content-type':'application/json'},body:JSON.stringify({customFilter:filter})});const data=await r.json();if(version===generation)result.value=data.text};emitter.on('query-data-rich',query);onBeforeUnmount(()=>emitter.off('query-data-rich',query));return()=>h('main',{style:params.has('layout')?{width:(params.get('width')||'1200')+'px',height:'240px'}:{}},[params.has('drawer')?h(Drawer,{filters:mobileFilterLayout(store.componentData).filters,availableFilters:mobileFilterLayout(store.componentData).availableFilters,views:{query:view},reportId:'demo'}):params.has('card')?h(Card):h(Query,{element,view,showPosition:'preview'}),h('output',{'data-testid':'richtext'},result.value),h('pre',{'data-testid':'filters'},JSON.stringify(last.value)),h('pre',{'data-testid':'state'},JSON.stringify(element.propValue.map(c=>({id:c.id,value:c.selectValue,map:c.mapValue})))),h('span',{'data-testid':'query-count'},count.value)])}}).use(pinia).use(ElementPlus,{namespace:'ed'}).component('Icon',{render:()=>h('span')}).use({install(app){app.config.globalProperties.$t=k=>k==='cron.to'?'至':k}}).mount('#app');`
  }
  await Promise.all(
    Object.entries(files).map(([name, content]) => fs.writeFile(path.join(dir, name), content))
  )
  const { createServer } = await import(
    pathToFileURL(path.join(frontend, 'node_modules/vite/dist/node/index.js'))
  )
  const { default: vue } = await import(
    pathToFileURL(require.resolve('@vitejs/plugin-vue', { paths: [frontend] }))
  )
  const bridge = path.join(dir, 'bridge.ts'),
    empty = path.join(dir, 'Empty.vue')
  const aliases = [
    ...[
      '@/hooks/web/useI18n',
      '@/store/modules/data-visualization/snapshot',
      '@/utils/utils',
      '@/utils/color',
      './com-info',
      './options'
    ].map(find => ({ find, replacement: bridge })),
    { find: '@/store/modules/data-visualization/dvMain', replacement: path.join(dir, 'store.ts') },
    { find: '@/utils/imgUtils', replacement: path.join(dir, 'images.ts') },
    { find: '@/api/dataset', replacement: path.join(dir, 'api.ts') },
    ...['./QueryConditionConfiguration.vue', './Tree.vue'].map(find => ({
      find,
      replacement: empty
    })),
    { find: '@', replacement: path.join(frontend, 'src') },
    {
      find: /^vue$/,
      replacement: require.resolve('vue/dist/vue.runtime.esm-bundler.js', { paths: [frontend] })
    },
    {
      find: /^pinia$/,
      replacement: require.resolve('pinia/dist/pinia.mjs', { paths: [frontend] })
    },
    {
      find: /^element-plus-secondary$/,
      replacement: path.join(frontend, 'node_modules/element-plus-secondary/es/index.mjs')
    },
    {
      find: 'element-plus-secondary/',
      replacement: path.join(frontend, 'node_modules/element-plus-secondary/')
    }
  ]
  server = await createServer({
    configFile: false,
    root: dir,
    cacheDir: path.join(dir, 'cache'),
    resolve: { alias: aliases, dedupe: ['vue', 'pinia'] },
    plugins: [
      {
        name: 'frozen-query-sources',
        enforce: 'pre',
        load(id) {
          return snapshots.get(id)
        }
      },
      vue(),
      {
        name: 'fixture-svg',
        enforce: 'pre',
        resolveId(id) {
          if (id.endsWith('.svg')) return '\0fixture-svg'
        },
        load(id) {
          if (id === '\0fixture-svg') return 'export default {render(){return null}}'
        }
      }
    ],
    server: { host: '127.0.0.1', port: 7098, strictPort: true, fs: { allow: [dir, frontend] } }
  })
  await server.listen()
})
test.afterAll(async () => {
  await server?.close()
  if (dir) await fs.rm(dir, { recursive: true, force: true })
})
const records = [
  { dept: '部门A', person: '人员甲', project: '项目一' },
  { dept: '部门A', person: '人员乙', project: '项目二' },
  { dept: '部门B', person: '人员丙', project: '项目三' }
]
const open = async (page, query = '') => {
  const errors = []
  page.on('pageerror', e => errors.push(e.message))
  await page.route('**/fixture/enum', async route => {
    const data = route.request().postDataJSON()
    if (query.includes('sorttest') && data.queryId === 'dept')
      return route.fulfill({ json: [{ dept: '2' }, { dept: '10' }, { dept: '1' }, { dept: '-2' }] })
    let filtered = records.filter(r =>
      (data.filter || []).every(f => !f.value?.length || f.value.includes(r[f.fieldId]))
    )
    if (
      query.includes('empty') &&
      data.queryId === 'person' &&
      (data.filter || []).some(f => f.value?.includes('部门B'))
    )
      filtered = []
    if ((data.filter || []).some(f => f.value?.includes('部门A')))
      await new Promise(r => setTimeout(r, 180))
    await route.fulfill({ json: filtered })
  })
  await page.route('**/fixture/auto', route =>
    route.fulfill({ json: query.includes('sorttest') ? ['2', '10', '1', '-2'] : [] })
  )
  await page.route('**/fixture/chart', async route => {
    const data = route.request().postDataJSON()
    const filtered = records.filter(r =>
      (data.customFilter || []).every(f => !f.value?.length || f.value.includes(r[f.fieldId]))
    )
    await route.fulfill({ json: { text: filtered.map(r => r.person).join('、') || '---' } })
  })
  await page.goto('http://127.0.0.1:7098/' + query)
  if (query.includes('drawer')) {
    await expect(page.locator('.mobile-filter-edge')).toBeVisible()
    return errors
  }
  if (query.includes('dropdown'))
    await expect(page.locator('.query-item').first().getByRole('combobox')).toBeVisible()
  else
    await expect(
      page
        .locator('.query-item')
        .first()
        .getByText(query.includes('sorttest') ? '10' : '部门A', { exact: true })
    ).toBeVisible()
  return errors
}
const choose = (page, index, label) =>
  page.locator('.query-item').nth(index).getByText(label, { exact: true }).click()
const state = page => page.getByTestId('state').textContent().then(JSON.parse)

test('连续三级级联：变更部门后无旧人员、旧项目，富文本查询按有效条件恢复', async ({ page }) => {
  const errors = await open(page)
  await choose(page, 0, '部门A')
  await choose(page, 1, '人员甲')
  await choose(page, 2, '项目一')
  await expect(page.getByTestId('richtext')).toHaveText('人员甲')
  await choose(page, 0, '部门B')
  await expect(page.getByTestId('richtext')).toHaveText('人员丙')
  await expect
    .poll(async () => {
      const s = await state(page)
      return s.slice(1).every(c => !c.value?.length && !c.map?.length)
    })
    .toBe(true)
  await choose(page, 1, '人员丙')
  await choose(page, 2, '项目三')
  await expect(page.getByTestId('richtext')).toHaveText('人员丙')
  expect(errors).toEqual([])
})
test('默认值重置：改选后反复重置均恢复完整三级默认值', async ({ page }) => {
  const errors = await open(page, '?defaults')
  await choose(page, 0, '部门B')
  await choose(page, 1, '人员丙')
  await choose(page, 2, '项目三')
  for (let i = 0; i < 2; i++) {
    await page.getByRole('button', { name: 'commons.adv_search.reset', exact: true }).click()
    await expect
      .poll(async () => {
        const s = await state(page)
        return s.map(c => c.value)
      })
      .toEqual(['部门A', '人员甲', '项目一'])
    await expect(page.getByTestId('richtext')).toHaveText('人员甲')
    await page.waitForTimeout(800)
    expect((await state(page)).map(c => c.value)).toEqual(['部门A', '人员甲', '项目一'])
  }
  expect(errors).toEqual([])
})
test('查询按钮：级联改选与重置只更新条件，点击查询后才更新结果', async ({ page }) => {
  const errors = await open(page, '?defaults&button')
  await page.waitForTimeout(900)
  const count = await page.getByTestId('query-count').textContent()
  await choose(page, 0, '部门B')
  await choose(page, 1, '人员丙')
  await page.waitForTimeout(500)
  expect(await page.getByTestId('query-count').textContent()).toBe(count)
  await page.getByRole('button', { name: 'commons.adv_search.search', exact: true }).click()
  await expect(page.getByTestId('richtext')).toHaveText('人员丙')
  const after = await page.getByTestId('query-count').textContent()
  await page.getByRole('button', { name: 'commons.adv_search.reset', exact: true }).click()
  await page.waitForTimeout(900)
  expect(await page.getByTestId('query-count').textContent()).toBe(after)
  await page.getByRole('button', { name: 'commons.adv_search.search', exact: true }).click()
  await expect(page.getByTestId('richtext')).toHaveText('人员甲')
  expect(errors).toEqual([])
})
test('快速改选：延迟的旧枚举响应不能覆盖新部门选项', async ({ page }) => {
  const errors = await open(page)
  await choose(page, 0, '部门A')
  await page.waitForTimeout(70)
  await choose(page, 0, '部门B')
  await expect(
    page.locator('.query-item').nth(1).getByText('人员丙', { exact: true })
  ).toBeVisible()
  await page.waitForTimeout(600)
  await expect(page.locator('.query-item').nth(1).getByText('人员甲', { exact: true })).toHaveCount(
    0
  )
  await expect(page.getByTestId('richtext')).toHaveText('人员丙')
  expect(errors).toEqual([])
})

test('多选子级：保留多项筛选，改选部门后清空并可继续选择', async ({ page }) => {
  const errors = await open(page, '?multiple')
  await choose(page, 0, '部门A')
  await choose(page, 1, '人员甲')
  await choose(page, 1, '人员乙')
  await expect(page.getByTestId('richtext')).toHaveText('人员甲、人员乙')
  await expect
    .poll(async () => Array.from((await state(page))[1].value))
    .toEqual(['人员甲', '人员乙'])
  await choose(page, 0, '部门B')
  await expect(page.getByTestId('richtext')).toHaveText('人员丙')
  expect((await state(page))[1].value).toEqual([])
  await choose(page, 1, '人员丙')
  await expect.poll(async () => Array.from((await state(page))[1].value)).toEqual(['人员丙'])
  expect(errors).toEqual([])
})
test('清空上级和全部清空：下级条件消失，恢复查询全集', async ({ page }) => {
  const errors = await open(page)
  await choose(page, 0, '部门A')
  await choose(page, 1, '人员甲')
  await choose(page, 2, '项目一')
  await expect(page.getByTestId('richtext')).toHaveText('人员甲')
  await choose(page, 0, '部门A')
  await expect(page.getByTestId('richtext')).toHaveText('人员甲、人员乙、人员丙')
  await expect
    .poll(async () => (await state(page)).every(c => !c.value?.length && !c.map?.length))
    .toBe(true)
  await choose(page, 0, '部门B')
  await choose(page, 1, '人员丙')
  await expect(page.getByTestId('richtext')).toHaveText('人员丙')
  await page.getByRole('button', { name: 'commons.clear', exact: true }).click()
  await expect(page.getByTestId('richtext')).toHaveText('人员甲、人员乙、人员丙')
  expect(errors).toEqual([])
})
test('实际单选下拉框：改选部门后富文本请求只携带新部门', async ({ page }) => {
  const errors = await open(page, '?dropdown')
  const pick = async (index, label) => {
    await page.locator('.query-item').nth(index).getByRole('combobox').click()
    await page.getByText(label, { exact: true }).last().click()
  }
  await pick(0, '部门A')
  await pick(1, '人员甲')
  await pick(2, '项目一')
  await expect(page.getByTestId('richtext')).toHaveText('人员甲')
  await pick(0, '部门B')
  await expect(page.getByTestId('richtext')).toHaveText('人员丙')
  expect((await state(page)).slice(1).every(c => !c.value?.length && !c.map?.length)).toBe(true)
  expect(errors).toEqual([])
})

test('下级枚举为空：页面清空失效子级，查询不残留旧人员和旧项目', async ({ page }) => {
  const errors = await open(page, '?empty')
  await choose(page, 0, '部门A')
  await choose(page, 1, '人员甲')
  await choose(page, 2, '项目一')
  await expect(page.getByTestId('richtext')).toHaveText('人员甲')
  await choose(page, 0, '部门B')
  await expect(page.getByTestId('richtext')).toHaveText('人员丙')
  await page.waitForTimeout(500)
  await expect(page.locator('.query-item').nth(1).locator('.select-item')).toHaveCount(0)
  expect((await state(page)).slice(1).every(c => !c.value?.length && !c.map?.length)).toBe(true)
  expect(errors).toEqual([])
})

for (const button of [false, true]) {
  test(`上下级绑定不同图表：清空下级后通知其图表，并遵循查询按钮（${button}）`, async ({
    page
  }) => {
    const errors = await open(page, '?split' + (button ? '&button' : ''))
    await choose(page, 0, '部门A')
    await choose(page, 1, '人员甲')
    if (button)
      await page.getByRole('button', { name: 'commons.adv_search.search', exact: true }).click()
    await expect(page.getByTestId('richtext')).toHaveText('人员甲')
    const count = await page.getByTestId('query-count').textContent()
    await choose(page, 0, '部门B')
    await expect.poll(async () => (await state(page))[1].value ?? '').toBe('')
    if (button) {
      await page.waitForTimeout(600)
      expect(await page.getByTestId('query-count').textContent()).toBe(count)
      await expect(page.getByTestId('richtext')).toHaveText('人员甲')
      await page.getByRole('button', { name: 'commons.adv_search.search', exact: true }).click()
    }
    await expect(page.getByTestId('richtext')).toHaveText('人员甲、人员乙、人员丙')
    expect(errors).toEqual([])
  })
}

const layout = page =>
  page.locator('.query-fields-container').evaluate(container => {
    const rect = e => {
      const r = e.getBoundingClientRect()
      return { x: r.x, y: r.y, right: r.right, bottom: r.bottom, w: r.width, h: r.height }
    }
    const fields = [...container.querySelectorAll('.query-field')].map(rect)
    const controls = [...container.querySelectorAll('.query-select')].map(rect)
    const actions = container.querySelector('.query-button')
    return {
      container: rect(container),
      fields,
      controls,
      actions: actions ? rect(actions) : null,
      overflow: container.scrollWidth - container.clientWidth,
      rowCount: new Set(controls.map(r => Math.round(r.y))).size
    }
  })

test('紧凑横排：普通筛选器与查询按钮在有限宽度下一行显示，放大后恢复原宽', async ({ page }) => {
  const errors = await open(page, '?layout&dropdown&width=850')
  await expect.poll(async () => (await layout(page)).rowCount).toBe(1)
  let m = await layout(page)
  expect(Math.abs(m.actions.y - m.controls.at(-1).y)).toBeLessThan(2)
  expect(m.actions.x).toBeGreaterThanOrEqual(m.controls.at(-1).right + 6)
  expect(m.container.h).toBeLessThanOrEqual(36)
  expect(m.overflow).toBeLessThanOrEqual(1)
  expect(m.controls.every(r => r.w >= 110)).toBe(true)
  await page.locator('main').evaluate(e => (e.style.width = '1300px'))
  await expect.poll(async () => Math.round((await layout(page)).controls[0].w)).toBe(230)
  expect(errors).toEqual([])
})

test('多个筛选器换行时查询按钮跟随最后一个筛选项，不独占一行', async ({ page }) => {
  const errors = await open(page, '?layout&dropdown&width=680&count=6&allactions')
  await expect.poll(async () => (await layout(page)).rowCount).toBeGreaterThan(1)
  const m = await layout(page)
  expect(Math.abs(m.actions.bottom - m.controls.at(-1).bottom)).toBeLessThan(2)
  expect(m.actions.x).toBeGreaterThan(m.controls.at(-1).x)
  expect(m.overflow).toBeLessThanOrEqual(1)
  const ys = [...new Set(m.controls.map(r => Math.round(r.y)))].sort((a, b) => a - b)
  for (let i = 1; i < ys.length; i++) expect(ys[i] - ys[i - 1]).toBeLessThanOrEqual(38)
  expect(errors).toEqual([])
})

test('窄容器：必要时自然换行，按钮和筛选框不越界', async ({ page }) => {
  const errors = await open(page, '?layout&dropdown&width=320&allactions')
  const m = await layout(page)
  expect(m.overflow).toBeLessThanOrEqual(1)
  expect(m.actions.right).toBeLessThanOrEqual(m.container.right + 1)
  expect(m.controls.every(r => r.right <= m.container.right + 1)).toBe(true)
  expect(errors).toEqual([])
})

test('垂直标签和自定义控件高度：按钮底部对齐且不增加额外空白', async ({ page }) => {
  const errors = await open(page, '?layout&dropdown&width=1200&vertical&height=48&title')
  await expect.poll(async () => Math.round((await layout(page)).actions.h)).toBe(48)
  const m = await layout(page)
  expect(Math.abs(m.actions.bottom - m.controls.at(-1).bottom)).toBeLessThan(2)
  expect(m.container.h).toBeLessThanOrEqual(82)
  expect(m.rowCount).toBe(1)
  expect(errors).toEqual([])
})

test('隐藏末项和切换按钮配置时动作组跟随最后一个可见筛选器', async ({ page }) => {
  const errors = await open(page, '?layout&dropdown&width=850&nolabel')
  await page.evaluate(() => window.setFilterVisibility(2, false))
  await expect(page.locator('.query-item')).toHaveCount(2)
  await expect(page.locator('.query-item').last().locator('.query-button')).toHaveCount(1)
  await page.evaluate(() => window.setFilterButtons([]))
  await expect(page.locator('.query-button')).toHaveCount(0)
  await page.evaluate(() => window.setFilterButtons(['sure']))
  await expect(page.locator('.query-item').last().locator('.query-button')).toHaveCount(1)
  expect((await layout(page)).rowCount).toBe(1)
  expect(errors).toEqual([])
})

test('日期、数值和文本组合筛选：保留真实控件且窄容器不产生横向滚动', async ({ page }) => {
  const errors = await open(page, '?layout&dropdown&mixed&width=760&count=4&allactions')
  await expect(page.locator('.range-paste-editor .ed-date-editor')).toBeVisible()
  await expect(page.locator('.num-search-select .ed-input-number')).toHaveCount(2)
  await expect(page.locator('.text-search-select .condition-value-input')).toHaveCount(2)
  await expect.poll(async () => (await layout(page)).overflow).toBeLessThanOrEqual(1)
  await expect
    .poll(async () => {
      const m = await layout(page)
      return Math.abs(m.actions.bottom - m.controls.at(-1).bottom)
    })
    .toBeLessThanOrEqual(2)
  await page.locator('main').evaluate(e => (e.style.width = '320px'))
  await expect.poll(async () => (await layout(page)).overflow).toBeLessThanOrEqual(1)
  expect(errors).toEqual([])
})

for (const source of [0, 1, 2]) {
  test(
    'source ' +
      source +
      ' real select applies descending, ascending, custom and default option order',
    async ({ page }) => {
      const errors = await open(page, '?sorttest&source=' + source)
      const values = () =>
        page.locator('.query-item').first().locator('.select-item').allTextContents()
      await expect.poll(values).toEqual(['10', '2', '1', '-2'])
      await page.evaluate(() => window.setFilterOrder('asc'))
      await expect.poll(values).toEqual(['-2', '1', '2', '10'])
      await page.evaluate(() => window.setFilterOrder('customSort'))
      await expect.poll(values).toEqual(['2', '1', '10', '-2'])
      await page.evaluate(() => window.setFilterOrder('default'))
      await expect.poll(values).toEqual(['2', '10', '1', '-2'])
      expect(errors).toEqual([])
    }
  )
}
test('published filter view renders the exact configured button list, including none', async ({
  page
}) => {
  const errors = await open(page, '?layout&dropdown&allactions')
  const buttons = page.locator('.query-button button')
  await expect(buttons).toHaveText(['清空', '重置', '查询'])
  await page.evaluate(() => window.setFilterButtons(['reset']))
  await expect(buttons).toHaveText(['重置'])
  await page.evaluate(() => window.setFilterButtons(['clear', 'reset']))
  await expect(buttons).toHaveText(['清空', '重置'])
  await page.evaluate(() => window.setFilterButtons([]))
  await expect(buttons).toHaveCount(0)
  expect(errors).toEqual([])
})

const cardSpacing = page =>
  page.evaluate(() => {
    const rect = selector => document.querySelector(selector).getBoundingClientRect()
    const card = rect('#card')
    const fields = rect('.query-fields-container')
    const title = document.querySelector('#card .title')?.getBoundingClientRect()
    return [
      (title || fields).top - card.top,
      card.bottom - fields.bottom,
      fields.left - card.left,
      card.right - fields.right,
      rect('#below').top - card.bottom
    ].map(Math.round)
  })

for (const mode of ['edit', 'preview']) {
  test(`仪表板查询栏 ${mode}：上下内边距同步变化，逐边模式单独调整底部`, async ({ page }) => {
    const errors = await open(page, '?layout&card&dropdown&count=2&width=980&' + mode)
    await expect.poll(() => cardSpacing(page)).toEqual([12, 12, 12, 12, 10])
    for (const top of [4, 0, 16, 12]) {
      await page.evaluate(value => window.setPadding({ mode: 'uniform', top: value }), top)
      await expect.poll(() => cardSpacing(page)).toEqual([top, top, top, top, 10])
    }
    await page.evaluate(() => window.setPadding({ mode: 'axis', top: 6, left: 15 }))
    await expect.poll(() => cardSpacing(page)).toEqual([6, 6, 15, 15, 10])
    for (const bottom of [2, 20]) {
      await page.evaluate(
        value => window.setPadding({ mode: 'per_edge', top: 6, left: 4, right: 7, bottom: value }),
        bottom
      )
      await expect.poll(() => cardSpacing(page)).toEqual([6, bottom, 4, 7, 10])
    }
    expect(errors).toEqual([])
  })
}

test('查询栏缩放和换行时按实际内容适配，保留手动高度及并排布局', async ({ page }) => {
  const errors = await open(page, '?layout&card&dropdown&width=450&title&scale=0.75')
  await expect.poll(async () => (await layout(page)).rowCount).toBeGreaterThan(1)
  await expect.poll(() => cardSpacing(page)).toEqual([9, 9, 9, 9, 10])
  await page.locator('main').evaluate(el => (el.style.width = '1150px'))
  await expect.poll(async () => (await layout(page)).rowCount).toBe(1)
  await expect.poll(() => cardSpacing(page)).toEqual([9, 9, 9, 9, 10])
  await page.evaluate(() => window.setRows(6))
  await expect(page.locator('#card')).toHaveCSS('height', '134px')
  expect(errors).toEqual([])
  await open(page, '?layout&card&dropdown&width=950&shared')
  await expect(page.locator('#card')).toHaveCSS('height', '62px')
})

test('移动筛选贴边拖动、位置恢复、应用和重置', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 })
  const errors = await open(page, '?drawer&dropdown&layout&count=2&width=390&noactions')
  const edge = page.locator('.mobile-filter-edge')
  const panel = page.getByRole('dialog')
  const rect = await edge.boundingBox()
  expect(rect.x + rect.width).toBeCloseTo(390)
  await page.mouse.move(rect.x + 10, rect.y + 20)
  await page.mouse.down()
  await page.mouse.move(rect.x + 10, rect.y - 80, { steps: 6 })
  await page.mouse.up()
  await expect(panel).not.toBeVisible()
  await page.reload()
  await expect(edge).toBeVisible()
  expect(Math.round((await edge.boundingBox()).y - rect.y)).toBe(-100)
  await edge.click()
  await expect(panel).toBeVisible()
  const pick = async name => {
    await panel.getByRole('combobox').first().click()
    await page.getByText(name, { exact: true }).last().click()
  }
  const apply = panel.locator('footer button').last()
  const count = page.getByTestId('query-count')
  const initial = Number(await count.textContent())
  await pick('部门B')
  expect((await state(page))[0].value).toBeUndefined()
  await expect(count).toHaveText(String(initial))
  await apply.click()
  await expect(page.getByTestId('richtext')).toHaveText('人员丙')
  await expect(count).toHaveText(String(initial + 1))
  await edge.click()
  await expect(panel.getByText('部门B', { exact: true })).toBeVisible()
  await panel.locator('footer button').first().click()
  await panel.locator('header button').click()
  await expect(edge).toBeVisible()
  expect((await state(page))[0].value).toBe('部门B')
  await edge.click()
  await apply.click()
  await expect(page.getByTestId('richtext')).toHaveText('人员甲、人员乙、人员丙')
  expect(errors).toEqual([])
})

test('移动筛选在只加入三个 Tab 的手机预览中恢复共用日期和城市，选择对三个图表生效', async ({
  page
}) => {
  await page.setViewportSize({ width: 375, height: 769 })
  const { fixtureScript } = module.require('../mobile-config-message/harness.cjs')
  await page.addInitScript({
    content: `(()=>{
      ${fixtureScript()}
      window.previewPayload=components=>{
        let payload
        const child={postMessage:message=>{payload=message.value}}
        fixture.newWindow.value={contentWindow:child}
        fixture.state.componentData.value=components
        fixture.handler({source:child,origin:fixture.origin.value,data:{type:'panelInit'}})
        return payload
      }
    })()`
  })
  const errors = await open(page, '?drawer&sharedTabs&dropdown&layout&count=2&width=375&noactions')
  const edge = page.locator('.mobile-filter-edge')
  const panel = page.getByRole('dialog')
  const rect = await edge.boundingBox()
  expect(rect.x + rect.width).toBeCloseTo(375)
  await edge.click()
  await expect(panel.getByText('城市', { exact: true })).toBeVisible()
  await expect(panel.locator('.range-paste-editor .ed-date-editor')).toBeVisible()
  await panel.getByRole('combobox').first().click()
  await page.getByText('部门B', { exact: true }).last().click()
  await panel.locator('footer button').last().click()
  await expect(page.getByTestId('richtext')).toHaveText('人员丙')
  for (const id of ['parent-chart', 'third', 'rich']) {
    const filters = await page.evaluate(name => window.switchTab(name), id)
    expect(filters).toHaveLength(1)
    expect(filters[0].value).toEqual(['部门B'])
    await expect(edge).toHaveCount(1)
    await expect(edge).toBeVisible()
  }
  expect(errors).toEqual([])
})

test('移动筛选切换 Tab 只有一个贴边入口，条件随当前页切换，已应用值保留', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 })
  const errors = await open(page, '?drawer&tabs&dropdown&layout&count=2&width=390&noactions')
  const edge = page.locator('.mobile-filter-edge')
  const panel = page.getByRole('dialog')
  await edge.click()
  await expect(panel.getByRole('combobox')).toHaveCount(2)
  await panel.getByRole('combobox').first().click()
  await page.getByText('部门B', { exact: true }).last().click()
  await panel.locator('footer button').last().click()
  await expect(page.getByTestId('richtext')).toHaveText('人员丙')
  await page.evaluate(() => window.switchTab('second'))
  await expect(edge).toHaveCount(1)
  await edge.click()
  await expect(panel.getByRole('combobox')).toHaveCount(1)
  await panel.locator('footer button').first().click()
  await panel.locator('header button').click()
  await page.evaluate(() => window.switchTab('empty'))
  await expect(edge).toBeHidden()
  await page.evaluate(() => window.switchTab('first'))
  await expect(edge).toBeVisible()
  await edge.click()
  await expect(panel.getByRole('combobox')).toHaveCount(2)
  await expect(panel.getByText('部门B', { exact: true })).toBeVisible()
  expect(errors).toEqual([])
})

test('移动筛选按钮紧跟最后一项，长表单滚动到底部后可操作', async ({ page }) => {
  await page.setViewportSize({ width: 393, height: 748 })
  for (const count of [2, 12]) {
    const errors = await open(page, '?drawer&dropdown&layout&width=393&noactions&count=' + count)
    await page.locator('.mobile-filter-edge').click()
    const panel = page.getByRole('dialog')
    const fields = panel.locator('.query-item')
    const apply = panel.locator('footer button').last()
    await expect(fields).toHaveCount(count)
    if (count === 2) {
      await expect(apply).toBeInViewport()
    } else {
      await expect(apply).not.toBeInViewport()
      await apply.scrollIntoViewIfNeeded()
      await expect(apply).toBeInViewport()
      await expect(panel.locator('header')).toBeInViewport()
    }
    const last = await fields.last().boundingBox()
    const gap = (await apply.boundingBox()).y - last.y - last.height
    expect(gap).toBeGreaterThanOrEqual(0)
    expect(gap).toBeLessThanOrEqual(20)
    await apply.click()
    await expect(panel).not.toBeVisible()
    expect(errors).toEqual([])
  }
})
