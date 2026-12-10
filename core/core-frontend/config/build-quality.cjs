// Report application source issues and optional production module/chunk graphs.
const fs = require('node:fs')
const path = require('node:path')
const ts = require('typescript')
const { parse } = require('@vue/compiler-sfc')
const { gzipSync } = require('node:zlib')

const normalize = value => value.replace(/\\/g, '/')
const nameOf = node => {
  if (!node) return undefined
  if (ts.isIdentifier(node) || ts.isStringLiteral(node) || ts.isNumericLiteral(node))
    return node.text
  if (ts.isComputedPropertyName(node) &&
      (ts.isStringLiteral(node.expression) || ts.isNumericLiteral(node.expression)))
    return node.expression.text
}

function scanScript(source, filename, offset = 0) {
  const ast = ts.createSourceFile(filename, source, ts.ScriptTarget.Latest, true,
    /\.[jt]sx$/.test(filename) ? ts.ScriptKind.TSX : ts.ScriptKind.TS)
  const findings = []
  const report = (node, kind, detail) =>
    findings.push({ file: filename, line: offset + ast.getLineAndCharacterOfPosition(node.getStart(ast)).line + 1, kind, detail })
  for (const error of ast.parseDiagnostics || []) {
    const line = ast.getLineAndCharacterOfPosition(error.start || 0).line + 1
    findings.push({ file: filename, line: line + offset, kind: 'parse', detail: ts.flattenDiagnosticMessageText(error.messageText, ' ') })
  }
  const visit = node => {
    if (ts.isObjectLiteralExpression(node)) {
      const seen = new Map()
      for (const property of node.properties) {
        // A getter and setter of the same property are intentionally paired.
        if (ts.isGetAccessor(property) || ts.isSetAccessor(property)) continue
        const key = nameOf(property.name)
        if (key === undefined) continue
        if (seen.has(key)) report(property, 'duplicate-key', key)
        seen.set(key, property)
      }
    }
    if (ts.isCallExpression(node) || ts.isNewExpression(node)) {
      const callee = node.expression
      const name = ts.isIdentifier(callee) ? callee.text :
        ts.isPropertyAccessExpression(callee) ? callee.name.text :
        ts.isElementAccessExpression(callee) && ts.isStringLiteral(callee.argumentExpression)
          ? callee.argumentExpression.text : undefined
      const receiver = ts.isPropertyAccessExpression(callee) || ts.isElementAccessExpression(callee)
        ? callee.expression : undefined
      const global = !receiver || (ts.isIdentifier(receiver) && ['window', 'globalThis', 'self'].includes(receiver.text))
      if (global && (name === 'eval' || name === 'Function')) report(node, 'dynamic-code', name)
      if (receiver && ts.isIdentifier(receiver) && receiver.text === 'console' && ['log', 'debug'].includes(name))
        report(node, 'debug-log', name)
    }
    ts.forEachChild(node, visit)
  }
  visit(ast)
  return findings
}

function scanSource(root) {
  const findings = []
  let files = 0
  const visit = dir => {
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      const file = path.join(dir, entry.name)
      if (entry.isDirectory()) visit(file)
      else if (entry.isFile() && /\.(vue|[jt]sx?)$/.test(file) && !file.endsWith('.d.ts')) {
        files++
        const relative = normalize(path.relative(root, file))
        const source = fs.readFileSync(file, 'utf8')
        if (!file.endsWith('.vue')) findings.push(...scanScript(source, relative))
        else {
          const { descriptor, errors } = parse(source, { filename: relative })
          for (const error of errors) findings.push({ file: relative, line: error.loc?.start?.line || 1, kind: 'parse', detail: String(error.message || error) })
          for (const block of [descriptor.script, descriptor.scriptSetup]) {
            if (!block || block.src) continue
            const ext = block.lang === 'tsx' || block.lang === 'jsx' ? 'tsx' : 'ts'
            const result = scanScript(block.content, relative + '.' + ext, block.loc.start.line - 1)
            findings.push(...result.map(item => ({ ...item, file: relative })))
          }
        }
      }
    }
  }
  visit(path.join(root, 'src'))
  return { files, findings }
}

// Strongly connected components of the resolved static module graph.
function findCycles(graph) {
  let next = 0
  const indices = new Map()
  const low = new Map()
  const stack = []
  const active = new Set()
  const cycles = []
  function visit(id) {
    indices.set(id, next)
    low.set(id, next++)
    stack.push(id)
    active.add(id)
    for (const dep of graph.get(id) || []) {
      if (!graph.has(dep)) continue
      if (!indices.has(dep)) {
        visit(dep)
        low.set(id, Math.min(low.get(id), low.get(dep)))
      } else if (active.has(dep)) low.set(id, Math.min(low.get(id), indices.get(dep)))
    }
    if (indices.get(id) !== low.get(id)) return
    const group = []
    let member
    do {
      member = stack.pop()
      active.delete(member)
      group.push(member)
    } while (member !== id)
    if (group.length > 1 || (graph.get(id) || []).includes(id)) cycles.push(group.sort())
  }
  for (const id of graph.keys()) if (!indices.has(id)) visit(id)
  return cycles.sort((a, b) => b.length - a.length)
}

function summarizeChunks(bundle) {
  const chunks = Object.values(bundle).filter(item => item.type === 'chunk')
  const byName = new Map(chunks.map(chunk => [chunk.fileName, chunk]))
  const sizes = new Map(chunks.map(chunk => [chunk.fileName, {
    bytes: Buffer.byteLength(chunk.code), gzipBytes: gzipSync(chunk.code).length
  }]))
  const closure = (entry, seen = new Set()) => {
    if (!byName.has(entry) || seen.has(entry)) return seen
    seen.add(entry)
    for (const dep of byName.get(entry).imports) closure(dep, seen)
    return seen
  }
  const entrypoints = chunks.filter(chunk => chunk.isEntry).map(chunk => {
    const dependencies = [...closure(chunk.fileName)]
    return {
      name: chunk.name, file: chunk.fileName, staticChunks: dependencies,
      bytes: dependencies.reduce((sum, name) => sum + sizes.get(name).bytes, 0),
      gzipBytes: dependencies.reduce((sum, name) => sum + sizes.get(name).gzipBytes, 0),
      dynamicImports: [...new Set(dependencies.flatMap(name => byName.get(name).dynamicImports))].sort()
    }
  })
  return {
    entrypoints,
    chunks: chunks.map(chunk => ({
      file: chunk.fileName, ...sizes.get(chunk.fileName),
      imports: chunk.imports, dynamicImports: chunk.dynamicImports,
      moduleCount: Object.keys(chunk.modules).length
    })).sort((a, b) => b.bytes - a.bytes)
  }
}

function createBuildQualityReportPlugin(root) {
  return {
    name: 'dataease-build-quality-report',
    apply: 'build',
    generateBundle(_options, bundle) {
      if (process.env.DATAEASE_BUILD_REPORT !== '1') return
      const prefix = normalize(path.resolve(root, 'src')) + '/'
      const local = id => normalize(id).startsWith(prefix)
      const relative = id => {
        const value = normalize(id)
        const marker = '/node_modules/'
        if (value.includes(marker)) return 'node_modules/' + value.split(marker).pop()
        if (value.startsWith(normalize(root) + '/')) return value.slice(normalize(root).length + 1)
        return value.startsWith('\0') ? '[virtual]' : path.basename(value)
      }
      const graph = new Map()
      const mixed = []
      for (const id of this.getModuleIds()) {
        const info = this.getModuleInfo(id)
        if (!info) continue
        if (local(id)) graph.set(id, info.importedIds.filter(local))
        if (info.importers.length && info.dynamicImporters.length) mixed.push({
          module: relative(id), staticImporters: info.importers.map(relative),
          dynamicImporters: info.dynamicImporters.map(relative)
        })
      }
      const report = {
        ...summarizeChunks(bundle),
        staticCycles: findCycles(graph).map(cycle => cycle.map(relative)),
        mixedImports: mixed,
        source: scanSource(root)
      }
      // Keep diagnostics out of production assets and avoid absolute machine paths.
      fs.writeFileSync(path.join(root, '.build-quality-report.json'), JSON.stringify(report, null, 2) + '\n')
      console.info('[DataEase build quality] .build-quality-report.json')
    }
  }
}

if (require.main === module) {
  const root = path.resolve(__dirname, '..')
  const result = scanSource(root)
  const counts = {}
  for (const finding of result.findings) {
    counts[finding.kind] = (counts[finding.kind] || 0) + 1
    console.log(finding.file + ':' + finding.line + ' [' + finding.kind + '] ' + finding.detail)
  }
  console.log(JSON.stringify({ files: result.files, counts }))
  if (process.argv.includes('--strict') && result.findings.some(item =>
    ['duplicate-key', 'dynamic-code', 'parse'].includes(item.kind))) process.exitCode = 1
}

module.exports = { scanScript, scanSource, findCycles, summarizeChunks, createBuildQualityReportPlugin }
