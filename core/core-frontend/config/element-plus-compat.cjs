// Compile-time migration only: do not monkey-patch Element Plus or suppress its warnings.
const path = require('node:path')
const fs = require('node:fs')
const { parse } = require('@vue/compiler-sfc')
const { parse: parseTemplate } = require('@vue/compiler-dom')
const MagicString = require('magic-string')

const kebab = name => name.replace(/([a-z0-9])([A-Z])/g, '$1-$2').toLowerCase()
const nameOf = prop => {
  if (prop.type === 6) return kebab(prop.name)
  if (prop.type === 7 && prop.name === 'bind' && prop.arg?.isStatic)
    return kebab(prop.arg.content)
}
const slotOf = prop =>
  prop.type === 7 && prop.name === 'slot' && prop.arg?.isStatic
    ? prop.arg.content
    : undefined

function migrateElementPlusTemplate(source, filename = 'component.vue') {
  const edits = []
  const review = []
  if (!/(?:el-(?:dialog|drawer|radio|checkbox|button)|El(?:Dialog|Drawer|Radio|Checkbox|Button))/.test(source))
    return { code: source, edits, review, map: null }
  const { descriptor, errors } = parse(source, { filename })
  const template = descriptor.template
  // Let the ordinary Vue compiler report malformed or unsupported templates.
  if (errors.length || !template || template.src || (template.lang && template.lang !== 'html'))
    return { code: source, edits, review, map: null }

  const offset = template.loc.start.offset
  if (source.slice(offset, offset + template.content.length) !== template.content)
    throw new Error('Unexpected Vue template source offsets: ' + filename)
  const ast = parseTemplate(template.content)
  const record = (node, message) =>
    review.push({ line: template.loc.start.line + node.loc.start.line - 1, message })
  const replace = (loc, text) => {
    const start = offset + loc.start.offset
    const end = offset + loc.end.offset
    edits.push({ start, end, text })
  }
  const rename = (prop, name) => {
    if (prop.type === 7) {
      replace(prop.arg.loc, name)
    } else {
      const loc = prop.loc
      const text = loc.source.slice(prop.name.length)
      replace(loc, name + text)
    }
  }
  const shorthand = prop => prop.type === 7 && (!prop.exp || !prop.exp.content.trim())
  const hasDefaultContent = node =>
    node.children.some(
      child =>
        (child.type === 2 && child.content.trim()) ||
        child.type === 5 ||
        (child.type === 1 &&
          !child.props.some(prop => prop.type === 7 && ['if', 'else-if', 'else', 'for'].includes(prop.name)) &&
          (child.tag !== 'template' ||
            !child.props.some(prop => slotOf(prop) && slotOf(prop) !== 'default')))
    )

  function walk(node, inCheckboxGroup = false) {
    if (node.type !== 1) {
      for (const child of node.children || []) walk(child, inCheckboxGroup)
      return
    }
    const tag = kebab(node.tag)
    const prop = name => node.props.find(item => nameOf(item) === name)
    const spread = node.props.some(item => item.type === 7 && item.name === 'bind' && !item.arg)
    const dynamicBind = node.props.some(
      item => item.type === 7 && item.name === 'bind' && item.arg && !item.arg.isStatic
    )

    if (tag === 'el-dialog' || tag === 'el-drawer') {
      // Only direct named slots of these components; never touch collapse/card/table slots.
      const slots = [node, ...node.children.filter(child => child.type === 1 && child.tag === 'template')]
        .flatMap(child => child.props.filter(item => item.type === 7 && item.name === 'slot'))
      const legacy = slots.filter(item => slotOf(item) === 'title')
      const header = slots.some(item => slotOf(item) === 'header')
      if (legacy.length && header) {
        record(node, 'Both title and header slots exist; review their conditional behavior manually.')
      } else {
        for (const item of legacy) replace(item.arg.loc, 'header')
      }
      if (slots.some(item => item.arg && !item.arg.isStatic))
        record(node, 'Dynamic dialog/drawer slot names require manual review.')
    }

    const radio = tag === 'el-radio' || tag === 'el-radio-button'
    const checkbox = tag === 'el-checkbox' || tag === 'el-checkbox-button'
    const label = prop('label')
    if ((radio || (checkbox && inCheckboxGroup)) && label && !prop('value')) {
      if (spread || dynamicBind) {
        record(node, 'Dynamic props may already provide value; review label migration manually.')
      } else if (shorthand(label)) {
        record(node, 'Shorthand label binding requires manual review.')
      } else if (hasDefaultContent(node)) {
        rename(label, 'value')
      } else {
        // Without a default slot, label also supplies the visible text.
        // Keep that prop and provide the same value without changing option captions.
        const value = label.type === 7
          ? label.loc.source.replace(label.arg.loc.source, 'value')
          : 'value' + label.loc.source.slice(label.name.length)
        edits.push({
          start: offset + label.loc.end.offset,
          end: offset + label.loc.end.offset,
          text: ' ' + value
        })
      }
    }
    if (checkbox) {
      for (const [legacy, replacement] of [['true-label', 'true-value'], ['false-label', 'false-value']]) {
        const item = prop(legacy)
        if (item && !prop(replacement)) {
          if (spread || dynamicBind || shorthand(item)) record(node, 'Dynamic checkbox props require manual review.')
          else rename(item, replacement)
        }
      }
    }
    if (tag === 'el-button' && prop('type')?.type === 6 && prop('type').value?.content === 'text')
      record(node, 'Legacy text button: verify visual equivalence before changing to text/link.')

    for (const child of node.children || []) walk(child, inCheckboxGroup || tag === 'el-checkbox-group')
  }

  walk(ast)
  if (!edits.length) return { code: source, edits, review, map: null }
  const result = new MagicString(source)
  for (const edit of edits) {
    if (edit.start === edit.end) result.appendLeft(edit.start, edit.text)
    else result.overwrite(edit.start, edit.end, edit.text)
  }
  return {
    code: result.toString(),
    edits,
    review,
    map: result.generateMap({ source: filename, includeContent: true, hires: true })
  }
}

function createElementPlusCompatibilityPlugin(root) {
  const src = path.resolve(root, 'src').replace(/\\/g, '/') + '/'
  return {
    name: 'dataease-element-plus-compatibility',
    enforce: 'pre',
    transform(source, id) {
      const file = id.replace(/\\/g, '/')
      if (!file.startsWith(src) || !file.endsWith('.vue')) return null
      const result = migrateElementPlusTemplate(source, id)
      return result.edits.length ? { code: result.code, map: result.map } : null
    }
  }
}

function scan(directory, write = false) {
  let files = 0
  let changed = 0
  let edits = 0
  let manual = 0
  const visit = dir => {
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      const file = path.join(dir, entry.name)
      if (entry.isDirectory()) visit(file)
      else if (entry.isFile() && file.endsWith('.vue')) {
        files++
        const original = fs.readFileSync(file, 'utf8')
        const result = migrateElementPlusTemplate(original, file)
        if (result.edits.length) {
          changed++
          edits += result.edits.length
          console.log(file + ': ' + result.edits.length + ' compatible API changes')
          if (write) fs.writeFileSync(file, result.code)
        }
        for (const item of result.review) {
          manual++
          console.log(file + ':' + item.line + ': ' + item.message)
        }
      }
    }
  }
  visit(directory)
  console.log(JSON.stringify({ files, changed, edits, manual, write }))
}

if (require.main === module) {
  const src = path.resolve(__dirname, '../src')
  if (process.argv.slice(2).some(arg => arg !== '--write'))
    throw new Error('Usage: node config/element-plus-compat.cjs [--write]')
  scan(src, process.argv.includes('--write'))
}

module.exports = { migrateElementPlusTemplate, createElementPlusCompatibilityPlugin }
