// Run: node --test tests/element-plus-compat/regression.cjs
const assert = require('node:assert/strict')
const { test } = require('node:test')
const fs = require('node:fs')
const path = require('node:path')
const { parse, compileTemplate } = require('@vue/compiler-sfc')
const { migrateElementPlusTemplate, createElementPlusCompatibilityPlugin } =
  require('../../config/element-plus-compat.cjs')

const root = path.resolve(__dirname, '../..')
const migrate = template => migrateElementPlusTemplate('<template>' + template + '</template>').code

test('dialog and drawer slots migrate without modifying title attributes or other component slots', () => {
  const code = migrate('<el-dialog title="Report"><template #title><b>Report</b></template><el-collapse-item><template #title>Keep</template></el-collapse-item></el-dialog><ElDrawer><template v-slot:title="p">{{ p }}</template></ElDrawer>')
  assert.match(code, /<el-dialog title="Report"><template #header>/)
  assert.match(code, /<el-collapse-item><template #title>Keep/)
  assert.match(code, /<ElDrawer><template v-slot:header="p">/)
})

test('radio and radio-button keep typed selection values and existing labels', () => {
  const code = migrate('<el-radio-group><el-radio :label="false">No</el-radio><el-radio-button label="left">Left</el-radio-button><ElRadio :label="item.id" :value="item.key">{{ item.name }}</ElRadio><el-radio label="Visible" /></el-radio-group>')
  assert.match(code, /<el-radio :value="false">No/)
  assert.match(code, /<el-radio-button value="left">Left/)
  assert.match(code, /<ElRadio :label="item.id" :value="item.key">/)
  assert.match(code, /<el-radio label="Visible" value="Visible" \/>/)
})

test('checkbox group migrates option values but boolean checkbox and table labels remain unchanged', () => {
  const code = migrate('<el-checkbox v-model="enabled" :label="t(\'Enabled\')" /><el-checkbox-group v-model="selected"><div><el-checkbox :label="item.id">{{ item.name }}</el-checkbox><el-checkbox-button label="A" /></div></el-checkbox-group><el-checkbox :true-label="1" :false-label="0" /><el-table-column label="Name" />')
  assert.match(code, /<el-checkbox v-model="enabled" :label="t\('Enabled'\)" \/>/)
  assert.match(code, /<el-checkbox :value="item.id">/)
  assert.match(code, /<el-checkbox-button label="A" value="A" \/>/)
  assert.match(code, /<el-checkbox :true-value="1" :false-value="0" \/>/)
  assert.match(code, /<el-table-column label="Name" \/>/)
})

test('native HTML void elements and unrelated controls are preserved', () => {
  const code = migrate('<input type="text"><el-dialog><template #title>Report</template></el-dialog><el-button type="text">Keep</el-button>')
  assert.match(code, /<input type="text">/)
  assert.match(code, /<el-dialog><template #header>/)
  assert.match(code, /<el-button type="text">Keep/)
})

test('ambiguous slot/prop combinations are reported without unsafe rewrites', () => {
  const source = '<template><el-dialog><template #title>A</template><template #header>B</template></el-dialog><el-radio v-bind="option" label="X">X</el-radio></template>'
  const result = migrateElementPlusTemplate(source)
  assert.equal(result.code, source)
  assert.equal(result.review.length, 2)
})

test('Vite pre-transform only processes application Vue files, never dependency or submodule code', () => {
  const plugin = createElementPlusCompatibilityPlugin(root)
  const source = '<template><el-dialog><template #title>Report</template></el-dialog></template>'
  const file = path.join(root, 'src/example.vue')
  const result = plugin.transform(source, file)
  assert.match(result.code, /#header/)
  assert.ok(result.map)
  assert.equal(plugin.transform(source, file + '?vue&type=template'), null)
  assert.equal(plugin.transform(source, path.join(root, 'node_modules/example.vue')), null)
  assert.equal(plugin.transform(result.code, file), null)
})

test('all application SFC templates can be scanned; migrated templates parse and compile idempotently', () => {
  const failures = []
  let count = 0
  const visit = dir => {
    for (const item of fs.readdirSync(dir, { withFileTypes: true })) {
      const file = path.join(dir, item.name)
      if (item.isDirectory()) visit(file)
      else if (item.isFile() && file.endsWith('.vue')) {
        count++
        const original = fs.readFileSync(file, 'utf8')
        const result = migrateElementPlusTemplate(original, file)
        if (!result.edits.length) continue
        const parsed = parse(result.code, { filename: file })
        if (parsed.errors.length) failures.push({ file, errors: parsed.errors })
        else {
          const template = compileTemplate({
            source: parsed.descriptor.template.content,
            filename: file,
            id: file
          })
          if (template.errors.length) failures.push({ file, errors: template.errors })
        }
        if (migrateElementPlusTemplate(result.code, file).edits.length)
          failures.push({ file, error: 'non-idempotent migration' })
      }
    }
  }
  visit(path.join(root, 'src'))
  assert.ok(count > 100, 'expected to scan the application source tree')
  assert.deepEqual(failures, [])
})
