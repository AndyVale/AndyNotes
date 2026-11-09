import {readFile} from 'node:fs/promises';
import {createHash} from 'node:crypto';
import vm from 'node:vm';
import assert from 'node:assert/strict';
const assets=new URL('../../engine/text/src/main/assets/math/',import.meta.url);
const runtime=await readFile(new URL('runtime.js',assets),'utf8');
const manifest=JSON.parse(await readFile(new URL('manifest.json',assets),'utf8'));
assert.equal(createHash('sha256').update(runtime).digest('hex'),manifest.sha256);
assert.equal(manifest.mathjax,'4.1.3');
let attempts=0;
const deny=()=>{attempts++;throw new Error('Resource access forbidden');};
const sandbox=vm.createContext({fetch:deny,XMLHttpRequest:deny,WebSocket:deny,__noteInjection:false},
  {codeGeneration:{strings:false,wasm:false}});
vm.runInContext(runtime,sandbox,{timeout:5000});
function render(source,display=false) {
  sandbox.request={source,display};
  return vm.runInContext('NoteMath.render(request.source,request.display)',sandbox,{timeout:3000});
}
for(const source of ['x^2+1','\\frac{a+b}{c}','\\sqrt{x}','\\begin{pmatrix}a&b\\\\c&d\\end{pmatrix}']) {
  const svg=render(source);assert.ok(svg.startsWith('<svg'));assert.ok(svg.includes('<path'));
  assert.ok(!/<(?:script|image|use|foreignObject)\b|\b(?:href|onload)=/i.test(svg));
  if(source==='x^2+1')for(const display of [false,true]) { const complete=render(source,display);assert.ok(complete.includes('data-latex="+"'));assert.ok(complete.includes('data-latex="1"')); }
}
const reject=['\\require{html}','\\href{javascript:alert(1)}{x}','\\includegraphics{https://attacker.invalid/pixel}',
  '\\input{file:///private-sentinel}','\\def\\x{\\x}\\x','\\newcommand{\\x}{x}\\x',
  '\\begin{array}{*{100000000}{c}}x\\end{array}','{'.repeat(65)+'x'+'}'.repeat(65),'x'.repeat(8193)];
for(const source of reject)assert.throws(()=>render(source));
const data=['<script>globalThis.__noteInjection=true</script>',
  '\\text{\";globalThis.__noteInjection=true;//}','${globalThis.__noteInjection=true}',
  '</script><img src=https://attacker.invalid/pixel onerror=alert(1)>','\\text{file:///private-sentinel}'];
for(const source of data) { try { const svg=render(source);assert.ok(!/<(?:script|image|foreignObject)\b|\b(?:href|onload)=/i.test(svg)); } catch(error) { if(error?.code==='ERR_ASSERTION')throw error; } }
assert.equal(sandbox.__noteInjection,false);assert.equal(attempts,0);
assert.ok(render('a+b').includes('<path'));
console.log(JSON.stringify({runtimeSha256:manifest.sha256,valid:4,rejected:reject.length,inert:data.length,resourceAttempts:attempts,injection:false}));
