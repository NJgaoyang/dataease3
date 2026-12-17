const test = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const { stripTypeScriptTypes } = require('node:module')
const source = fs.readFileSync(
  path.join(__dirname, '../../src/views/ai-report/reportDiscovery.ts'),
  'utf8'
)
const load = async () => {
  const js = stripTypeScriptTypes(source)
  return (await import('data:text/javascript,' + encodeURIComponent(js))).rankAuthorizedDatasets
}
const ids = Array.from({ length: 236 }, (_, i) => String(i + 1))
const result = id => ({ matches: [{ id, name: id, score: Number(id), matched: [id] }], revision: 'a' })

test('global top five includes late authorized datasets and pins each page', async () => {
  const rank = await load()
  const seen = []
  const rows = await rank(ids, async (page, revision) => {
    assert.equal(revision, seen.length ? 'a' : undefined)
    assert.ok(page.length <= 32)
    seen.push(...page)
    return result(page.at(-1))
  }, () => true)
  assert.deepEqual(seen, ids)
  assert.deepEqual(rows.map(row => row.id), ['236', '224', '192', '160', '128'])
})
test('never returns partial, stale or out-of-scope matches', async () => {
  const rank = await load()
  const ok = () => true
  await assert.rejects(rank(ids, async () => result('999'), ok))
  await assert.rejects(rank(ids, async (page, rev) => ({
    ...result(page[0]), revision: rev ? 'changed' : 'a'
  }), ok))
  let active = true
  await assert.rejects(rank(ids, async page => {
    active = false
    return result(page[0])
  }, () => active))
})
