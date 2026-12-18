// Run with the Node 24 runtime specified by the frontend POM.
const { test } = require('node:test')
const assert = require('node:assert/strict')
const {
  composeReportReferences,
  fits,
  prepareReportImage,
  readReportReferences,
  referenceLayout,
  suggestReferenceBounds
} = require('../../src/views/ai-report/reportImage.ts')

const file = { size: 1024, type: 'image/png' }
const region = { x: 0, y: 0, width: 3840, height: 2160 }
const item = { file, width: region.width, height: region.height, crop: region }
const signal = new AbortController().signal

test('refuses oversized, unsupported or empty inputs before decoding', async () => {
  const large = { ...file, size: 9 * 1024 * 1024 }
  for (const files of [
    [],
    Array(5).fill(file),
    [large, large, large],
    [{ ...file, size: 0 }],
    [{ ...file, type: 'image/svg+xml' }],
    [{ ...file, size: 11 * 1024 * 1024 }]
  ]) {
    await assert.rejects(readReportReferences(files, signal), /unsupported image/)
  }
})

test('keeps all layouts inside the wire size with no panels overlapping', () => {
  for (let size = 1; size <= 4; size++) {
    for (let columns = 1; columns <= size; columns++) {
      const layout = referenceLayout(Array(size).fill(item), columns)
      assert.ok(layout.width <= 1920 && layout.height <= 1920)
      assert.equal(layout.panels.length, size)
      for (const [index, panel] of layout.panels.entries()) {
        assert.ok(fits(panel, layout.width, layout.height))
        for (const prior of layout.panels.slice(0, index)) {
          assert.ok(prior.x + prior.width < panel.x || prior.y + prior.height < panel.y)
        }
      }
    }
  }
  for (const invalid of [0, 2, 1.1, Infinity]) {
    assert.throws(() => referenceLayout([item], invalid), /invalid reference layout/)
  }
})

test('does not clip invalid selections into a larger or different region', async () => {
  for (const crop of [
    { ...region, x: -1 },
    { ...region, y: 1 },
    { ...region, height: NaN },
    { ...region, width: 10.2 },
    { ...region, width: 0 }
  ]) {
    await assert.rejects(composeReportReferences([{ ...item, crop }], 1, signal), /invalid/)
  }
})

test('cancels a stale decode, closes its bitmap and does not read a second file', async () => {
  const controller = new AbortController()
  let closed = 0
  let reads = 0
  global.createImageBitmap = async () => {
    reads++
    controller.abort()
    return { ...region, close: () => closed++ }
  }
  try {
    await assert.rejects(readReportReferences([file, file], controller.signal), /cancelled/)
    assert.equal(closed, 1)
    assert.equal(reads, 1)
  } finally {
    delete global.createImageBitmap
  }
})

test('isolates crop pixels before scaling, closes every bitmap and bounds output', async () => {
  let closed = 0
  let calls = 0
  const draws = []
  let encoded = 'data:image/jpeg;base64,abc'
  global.createImageBitmap = async (source, ...args) => {
    calls++
    return { ...region, args, close: () => closed++ }
  }
  const canvas = {
    getContext: () => ({
      fillRect() {},
      drawImage(bitmap, ...args) {
        draws.push([bitmap.args, ...args])
      }
    }),
    toDataURL: () => encoded
  }
  global.document = { createElement: () => canvas }
  try {
    assert.equal(await prepareReportImage(file), encoded)
    assert.deepEqual(draws.pop(), [[], 0, 0, 1920, 1080])
    const refs = await readReportReferences([file, file], signal)
    refs[0].crop = { x: 80, y: 20, width: 320, height: 240 }
    assert.equal(await composeReportReferences(refs, 2, signal), encoded)
    assert.deepEqual(draws.at(-2)[0], [80, 20, 320, 240])
    assert.deepEqual(draws.at(-1)[0], [])
    encoded = 'data:image/jpeg;base64,' + 'A'.repeat(950000)
    await assert.rejects(composeReportReferences(refs, 1, signal), /exceeds request limit/)
    assert.equal(closed, calls)
  } finally {
    delete global.createImageBitmap
    delete global.document
  }
})

test('edge matching ignores isolated text and adjusts only nearby sustained borders', () => {
  const width = 720
  const height = 480
  const data = new Uint8ClampedArray(width * height * 4)
  const image = { data, width, height }
  const initial = Object.freeze({ x: 8, y: 8, width: 20, height: 16 })
  const fill = (x, y, w, h) => {
    for (let i = y; i < y + h; i++) {
      data.fill(255, (i * width + x) * 4, (i * width + x + w) * 4)
    }
  }
  fill(84, 104, 10, 12)
  assert.deepEqual(suggestReferenceBounds(image, initial), initial)
  fill(90, 70, 200, 180)
  assert.deepEqual(suggestReferenceBounds(image, initial), { x: 9, y: 7, width: 20, height: 18 })
})
