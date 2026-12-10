const assert = require('node:assert/strict')
const { test } = require('node:test')
const fs = require('node:fs')
const vm = require('node:vm')
const ts = require('typescript')
const { CanceledError } = require('axios')
const exposed = {}
vm.runInNewContext(ts.transpileModule(fs.readFileSync('src/utils/chartStreamTransport.ts','utf8'), {
  compilerOptions: {module:ts.ModuleKind.CommonJS,target:ts.ScriptTarget.ES2020}
}).outputText, {exports:exposed,require,AbortController,TextDecoder,setInterval,clearInterval})
const make=exposed.createChartStreamTransport
const frame=(id,done,revision='7')=>JSON.stringify({available:true,done,revision,scope:'1;42:3',items:[{requestId:id,code:0,data:{name:'中文'}}]})+'\n'
const stream=chunks=>new ReadableStream({start(c){for(const part of chunks)c.enqueue(part);c.close()}})
const bytes=s=>new TextEncoder().encode(s)
test('split UTF8 NDJSON frames deliver independently from the same request',async()=>{
  let opened=0;const seen=[]
  const a=bytes(frame('a',false)),b=bytes(frame('b',true))
  const result=await make(async()=>{opened++;return stream([a.slice(0,7),a.slice(7,a.length-2),a.slice(-2),b])},(revision,scope)=>revision==='7'&&scope==='1;42:3')([],items=>seen.push(...items),()=>true)
  assert.equal(opened,1);assert.equal(seen[0].requestId,'a');assert.equal(result.items[0].requestId,'b')
  assert.equal(result.items[0].data.name,'中文')
})
test('stale revision rejects later frame without replay',async()=>{
  const seen=[]
  await assert.rejects(make(async()=>stream([bytes(frame('a',false)),bytes(frame('b',true,'8'))]),revision=>revision==='7')([],items=>seen.push(...items),()=>true),CanceledError)
  assert.equal(seen.length,1)
})
test('incomplete stream and invalid opt-out are never treated as retryable',async()=>{
  await assert.rejects(make(async()=>stream([bytes(frame('a',false))]),()=>true)([],()=>{},()=>true),/Incomplete/)
  await assert.rejects(make(async()=>stream([bytes(frame('a',false)),bytes('{"available":false,"done":true,"items":[]}\n')]),()=>true)([],()=>{},()=>true),/Invalid/)
})
