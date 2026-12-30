const assert=require('node:assert/strict'), fs=require('node:fs');
const src=fs.readFileSync(process.argv[2] || __dirname+'/web/codex.js','utf8');
assert.doesNotMatch(src,/thread\/route|routePlan|askRoute|routeInput|semanticRouting/);
const body=src.slice(src.indexOf('  async function openRequestedSession'),src.indexOf("  $('composer').onsubmit"));
const run=Function('draft','pending','target','entry',`
let thread='a',session={threads:[{id:'a'},{id:'b'}]},voiceListener=()=>{},voiceBinding,submitting=false,turn=null,overlaySelection=null,activityKnown=true;
const threadOptions=()=>{},field={value:pending},$=()=>field,hasAttachments=()=>false,status=()=>{},voiceId=()=>thread,resizePrompt=()=>{};
async function openThread(id,valid){if(valid())thread=id;}
${body}
return openRequestedSession({threadId:'a',target,draft,entry}).then(()=>[thread,field.value,voiceBinding]);
`);
(async()=>{
assert.deepEqual(await run('查询进度','','b'),['b','查询进度',{source:'a',target:'b'}]);
assert.deepEqual(await run('','编辑中','b'),['a','编辑中',undefined]);
assert.deepEqual(await run('','','unknown'),['a','',undefined]);
assert.deepEqual(await run('','','b'),['b','',{source:'a',target:'b'}]);
assert.deepEqual(await run('','','new',{id:'new'}),['new','',{source:'a',target:'new'}]);
console.log('direct input and navigation tests passed');
})();
