import {mathjax} from '@mathjax/src/mjs/mathjax.js';
import {TeX} from '@mathjax/src/mjs/input/tex.js';
import '@mathjax/src/mjs/input/tex/ams/AmsConfiguration.js';
import {SVG} from '@mathjax/src/mjs/output/svg.js';
import {liteAdaptor} from '@mathjax/src/mjs/adaptors/liteAdaptor.js';
import {RegisterHTMLHandler} from '@mathjax/src/mjs/handlers/html.js';
import {MathJaxTexFont} from '@mathjax/mathjax-tex-font/mjs/svg.js';

// Dynamic tables are statically imported by build.mjs. No runtime loader is permitted.
mathjax.asyncLoad=()=>{throw new Error('Resource loading is disabled');};
const adaptor=liteAdaptor();
RegisterHTMLHandler(adaptor);
const font=new MathJaxTexFont();
for(const entry of Object.values(MathJaxTexFont.dynamicFiles)) {
  entry.setup(font);entry.promise=Promise.resolve();
}
const LIMITS=Object.freeze({source:8192,depth:64,svg:1048576});
function validateSource(source) {
  if(typeof source!=='string'||source.length>LIMITS.source||source.includes('\0'))throw new Error('Formula input limit');
  let depth=0;
  for(let i=0;i<source.length;i++) {
    if(source[i]==='\\'){i++;continue;}
    if(source[i]==='{') {if(++depth>LIMITS.depth)throw new Error('Formula nesting limit');}
    else if(source[i]==='}' && --depth<0)throw new Error('Invalid formula');
  }
  if(depth!==0)throw new Error('Invalid formula');
  // Bound alignment padding and deny programmable/repeated array templates.
  const environments=new Set(['matrix','pmatrix','bmatrix','Bmatrix','vmatrix','Vmatrix','smallmatrix','cases','aligned','gathered','split']);
  for(const match of source.matchAll(/\\(?:begin|end)\s*\{([A-Za-z*]+)\}/g)) {
    if(!environments.has(match[1]))throw new Error('Unsupported formula environment');
  }
  let rows=1,columns=1,maximum=1;
  for(let i=0;i<source.length;i++) {
    if(source[i]==='\\') {
      if(source[i+1]==='\\') {rows++;maximum=Math.max(maximum,columns);columns=1;}
      i++;continue;
    }
    if(source[i]==='&')columns++;
  }
  maximum=Math.max(maximum,columns);
  if(rows>32||maximum>32||rows*maximum>1024)throw new Error('Formula matrix limit');
}
function render(source,display=false) {
  validateSource(source);
  // Fresh parser/document prevents labels, definitions or equation state leaking across fields.
  const tex=new TeX({packages:['base','ams'],maxBuffer:8192,maxMacros:1000,maxTemplateSubtitutions:1000,
    formatError:()=>{throw new Error('Invalid or unsupported formula');}});
  const svg=new SVG({font,fontCache:'none',internalSpeechTitles:false,linebreaks:{inline:false},displayOverflow:'overflow'});
  const doc=mathjax.document('',{InputJax:tex,OutputJax:svg});
  const node=doc.convert(source,{display:display===true,em:1000,ex:442,containerWidth:128000});
  const root=adaptor.firstChild(node);
  if(adaptor.childNodes(node).length!==1 || adaptor.kind(root)!=='svg')throw new Error('Formula must produce one complete SVG');
  const result=adaptor.outerHTML(root);
  if(result.length>LIMITS.svg)throw new Error('Formula output limit');
  return result;
}
globalThis.NoteMath=Object.freeze({render,limits:LIMITS,version:'4.1.3'});
// Only the app's exact-origin bootstrap can create the private channel. No native JS bridge.
if(typeof window!=='undefined')window.addEventListener('message',event=>{
  const nonce=document.querySelector('meta[name=math-bridge]')?.content;
  if(!nonce||event.data!==`connect:${nonce}`||event.ports.length!==1||!['','null','https://math.notetaking.invalid'].includes(event.origin))return;
  const port=event.ports[0];
  port.onmessage=message=>{
    let id=null;
    try {
      if(typeof message.data!=='string'||message.data.length>32768)throw new Error('Request limit');
      const request=JSON.parse(message.data);id=request.id;
      if(!Number.isSafeInteger(id)||typeof request.display!=='boolean')throw new Error('Invalid request');
      port.postMessage(JSON.stringify({id,svg:render(request.source,request.display)}));
    } catch(_) {port.postMessage(JSON.stringify({id,error:'The formula is invalid, unsupported, or exceeds a safe limit.'}));}
  };
  port.postMessage(JSON.stringify({ready:true,version:'4.1.3'}));
},{once:true});
