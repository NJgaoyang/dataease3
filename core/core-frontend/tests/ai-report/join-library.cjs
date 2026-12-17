// Run the real drawer actions with synthetic identities and requests. No browser, model or DB.
const { test } = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const vm = require('node:vm')
const { stripTypeScriptTypes } = require('node:module')
const source = fs
  .readFileSync(path.join(__dirname, '../../src/views/ai-report/AiReportDetailJoin.vue'), 'utf8')
  .split('</script>')[0]
  .split('\n')
  .slice(1)
  .join('\n')
  .replace(/^import[\s\S]*? from [^\n]+\n/gm, '')
const body = stripTypeScriptTypes(source, { mode: 'transform' })

function fixture() {
  const calls = []
  let active = true
  let invalidate
  const filters = Array.from({ length: 6 }, (_, i) => ({
    fieldId: '12',
    operator: 'gt',
    value: String(i)
  }))
  const plan = {
    engine: 'native',
    query: {
      mode: 'left',
      confirmed: true,
      left: { datasetId: '1', key: '11', fields: ['11', '12'], filters },
      right: { datasetId: '2', key: '21', fields: ['21', '22'] }
    }
  }
  const sandbox = {
    defineProps: () => ({ datasets: [{ id: '1' }, { id: '2' }] }),
    defineEmits: () => (...args) => calls.push(['emit', ...args]),
    useJoinPlanI18n: () => ({ t: key => key }),
    ref: value => ({ value }),
    computed: get => ({ get value() { return get() } }),
    reactive: value => value,
    watch() {},
    onBeforeUnmount() {},
    onMounted: action => action(),
    captureAuthScope: () => () => active,
    policyRuntimeBlocked: () => !active,
    retainPolicyRuntime: callback => {
      invalidate = callback
      return () => {}
    },
    AbortController,
    listJoinPlans: async () => [{ name: 'plan', id: 'p' }],
    readJoinPlan: async () => plan,
    previewJoinPlan: async input => {
      calls.push(['preview', input])
      return { ticket: 'first', datasetCandidate: false, result: { limited: false, rows: [] } }
    },
    saveJoinPlan: async (...args) => {
      calls.push(['save', ...args])
      return { id: 'new', name: 'plan' }
    },
    ElMessageBox: { confirm: async () => {} }
  }
  const drawer = vm.runInNewContext(
    body + '\n;({ choices, selected, confirmed, ticket, sides, run, ready, save, restore, name })',
    sandbox
  )
  drawer.selected.value = 'p'
  drawer.choices.value = [
    [{ id: '11', deType: 0 }, { id: '12', deType: 3 }],
    [{ id: '21', deType: 0 }, { id: '22', deType: 2 }]
  ]
  return { drawer, plan, calls, sandbox, revoke: () => { active = false; invalidate() } }
}

test('restoring all six filters requires reconfirmation and never replays a saved query', async () => {
  const { drawer, plan, calls } = fixture()
  await drawer.restore()
  await drawer.run()
  assert.equal(calls.length, 0)
  drawer.confirmed.value = true
  assert.equal(drawer.ready.value, true)
  await drawer.run()
  assert.deepEqual(JSON.parse(JSON.stringify(calls[0][1])), plan)
  await drawer.save(false)
  await drawer.save(false)
  assert.equal(calls.length, 2)
  assert.deepEqual(calls[1], ['save', 'first', 'plan', false])
  drawer.sides[0].filters.push(plan.query.left.filters[0])
  assert.equal(drawer.ready.value, false)
})

test('a permission change while confirmation is open discards the ticket and prevents saving', async () => {
  const { drawer, calls, sandbox, revoke } = fixture()
  await drawer.restore()
  drawer.confirmed.value = true
  await drawer.run()
  sandbox.ElMessageBox.confirm = async () => revoke()
  await drawer.save(false)
  assert.equal(drawer.ticket.value, '')
  assert.equal(drawer.name.value, '')
  assert.equal(calls.length, 1)
})

test('a missing filter column cannot be silently omitted on reload', async () => {
  const { drawer, calls } = fixture()
  await drawer.restore()
  drawer.sides[0].filters[5].fieldId = '999'
  drawer.confirmed.value = true
  await drawer.run()
  assert.equal(drawer.ready.value, false)
  assert.equal(calls.length, 0)
})
