const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { resolve } = require('node:path')
const { test } = require('node:test')
const directory = resolve(__dirname, '../../src/views/chart/components/views/components')
const s2 = readFileSync(resolve(directory, 'ChartComponentS2.vue'), 'utf8')
const g2 = readFileSync(resolve(directory, 'ChartComponentG2Plot.vue'), 'utf8')

test('completed S2 data query flushes rendering without waiting for style debounce', () => {
  assert.match(s2, /await renderChart\(res as unknown as Chart, resetPageInfo, true\)/)
  assert.match(s2, /if \(dataReady\) debounceRender\.flush\(\)/)
  assert.match(s2, /version === chartRenderVersion/)
})

test('completed G2 data query retains render queue but skips fixed delay', () => {
  assert.match(g2, /await renderChart\(res, complete, autoRefresh, true\)/)
  assert.match(g2, /renderG2\(chart, chartView as G2ChartView<any, any>, autoRefresh, dataReady\)/)
  assert.match(g2, /dataReady \? 0 : 300/)
  assert.match(g2, /chartComponentUnmounted \|\| version !== chartRenderVersion/)
})
