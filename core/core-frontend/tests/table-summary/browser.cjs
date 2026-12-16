const { test, expect } = module.require(process.env.PLAYWRIGHT_TEST_MODULE || '@playwright/test')
const ts = module.require('typescript')
const { readFileSync } = module.require('node:fs')
const path = module.require('node:path')
const panel = path.resolve(__dirname, '../../src/views/chart/components/js/panel')
const read = file => readFileSync(path.join(panel, file), 'utf8')
const compile = source =>
  ts.transpileModule(source, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }
  }).outputText
for (const type of ['table-normal', 'table-info']) {
  const source = read('charts/table/' + type + '.ts')
  const start = source.indexOf('protected configSummaryRowAndIndex(')
  const method = compile(
    'class Renderer {' + source.slice(start, source.indexOf('\n  }', start) + 4) + '}'
  )
  test(
    type + ' 短页汇总紧贴最后一行，长页滚动时固定到底部，缩放和横向滚动保持对齐',
    async ({ page }) => {
      const errors = []
      page.on('pageerror', error => errors.push(error.message))
      await page.setContent('<div id="host"></div>')
      await page.addScriptTag({
        path: path.resolve(__dirname, '../../node_modules/@antv/s2/dist/s2.min.js')
      })
      await page.addScriptTag({
        content: `
    const {TableDataCell}=S2
    const CustomDataCell=TableDataCell, DetailDataCell=TableDataCell, SummaryCell=TableDataCell
    const parseJson=v=>v,filter=(data,test)=>data.filter(test)
    ${method}
    window.mount=async ({count,freeze})=>{
      window.sheet?.destroy()
      const fields=['city','value','x','y','z','w'].map((dataeaseName,i)=>({dataeaseName,deType:i?2:0}))
      const data=Array.from({length:count},(_,i)=>({city:'城市'+i,value:i,x:i+1}))
      const chart={customAttr:{basicStyle:{showSummary:true,summaryLabel:'汇总'},tableCell:{},tableHeader:{tableTitleHeight:30}},
        xAxis:fields,yAxis:fields.slice(1),data:{fields,fullSummary:{SUMMARY:true,value:692,x:558}}}
      const cfg={fields:{columns:fields.map(f=>f.dataeaseName)},data}
      const options={width:420,height:300,seriesNumber:{enable:false},frozen:{colCount:freeze},style:{dataCell:{height:30},colCell:{height:30,width:125}}}
      new Renderer().configSummaryRowAndIndex(chart,{},options,cfg,new Set())
      window.sheet=new S2.TableSheet(document.querySelector('#host'),cfg,options)
      await sheet.render()
    }
    window.inspectTotal=()=>{
      const f=sheet.facet,groups=f.frozenGroups,center=groups.frozenTrailingRowGroup
      const cell=group=>group.children.find(c=>c.getMeta)
      const total=cell(center),left=cell(groups.frozenBottomLeftGroup) || total
      const lastIndex=sheet.dataSet.getDisplayDataSet().length-2
      const last=f.panelScrollGroup.children.find(c=>c.getMeta?.().rowIndex===lastIndex)?.getBBox()
      const bottom=f.panelBBox.y+f.panelBBox.height-total.getBBox().height
      return {top:total.getBBox().y, leftTop:left.getBBox().y, x:total.getBBox().x, bottom,
        lastBottom:last && last.y+last.height,
        clip:center.style.clipPath.style.y, scroll:f.getScrollOffset(),label:left.getMeta().fieldValue,
        value:sheet.dataSet.getDisplayDataSet().at(-1).value}
    }`
      })
      const inspect = () => page.evaluate(() => window.inspectTotal())
      const checkPosition = (position, fits) => {
        if (fits) {
          expect(position.lastBottom).toBeDefined()
          expect(position.top).toBeCloseTo(position.lastBottom)
        } else {
          expect(position.top).toBeCloseTo(position.bottom)
        }
        expect(position.leftTop).toBeCloseTo(position.top)
        expect(position.clip).toBeCloseTo(position.top)
      }
      for (const [count, freeze] of [
        [20, 1],
        [3, 1],
        [2, 1],
        [20, 0],
        [1, 0]
      ]) {
        await page.evaluate(n => window.mount(n), { count, freeze })
        const before = await inspect()
        expect(before.label).toBe('汇总')
        expect(before.value).toBe(692)
        checkPosition(before, count < 20)
        await page.evaluate(() =>
          sheet.facet.scrollImmediately({ offsetY: { value: 130 }, offsetX: { value: 55 } })
        )
        const scrolled = await inspect()
        if (count === 20) expect(scrolled.scroll.scrollY).toBeGreaterThan(0)
        expect(scrolled.scroll.scrollX).toBeGreaterThan(0)
        expect(scrolled.x).toBeCloseTo(before.x - scrolled.scroll.scrollX)
        expect(scrolled.top).toBeCloseTo(before.top)
        checkPosition(scrolled, count < 20)
        expect(scrolled.value).toBe(692)
        await page.evaluate(async () => {
          sheet.changeSheetSize(410, 740)
          await sheet.render()
        })
        const resized = await inspect()
        checkPosition(resized, true)
        await page.evaluate(async () => {
          sheet.changeSheetSize(420, 300)
          await sheet.render()
        })
        checkPosition(await inspect(), count < 20)
      }
      expect(errors).toEqual([])
    }
  )
}
