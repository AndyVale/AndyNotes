import {build} from 'esbuild';
import {readFile,readdir,mkdir,writeFile,copyFile} from 'node:fs/promises';
import {resolve,dirname} from 'node:path';
import {createHash} from 'node:crypto';
import {fileURLToPath} from 'node:url';
const root=dirname(fileURLToPath(import.meta.url));
const target=resolve(root,'../../engine/text/src/main/assets/math');
const dynamic=await readdir(resolve(root,'node_modules/@mathjax/mathjax-tex-font/mjs/svg/dynamic')).catch(()=>[]);
const imports=dynamic.filter(x=>x.endsWith('.js')).sort().map(x=>`import '@mathjax/mathjax-tex-font/mjs/svg/dynamic/${x}';`).join('\n');
const renderer=await readFile(resolve(root,'renderer.mjs'),'utf8');
const result=await build({stdin:{contents:imports+'\n'+renderer,resolveDir:root,sourcefile:'math-runtime.mjs'},bundle:true,write:false,
  format:'iife',platform:'browser',target:'es2020',minify:true,legalComments:'eof',metafile:true});
await mkdir(target,{recursive:true});
const body=result.outputFiles[0].contents;
await writeFile(resolve(target,'runtime.js'),body);
await copyFile(resolve(root,'node_modules/@mathjax/src/LICENSE'),resolve(target,'LICENSE-MathJax.txt'));
await copyFile(resolve(root,'LICENSE-MathJax-TeX-Fonts.txt'),resolve(target,'LICENSE-MathJax-TeX-Fonts.txt'));
const dependencies=Object.keys(result.metafile.inputs).sort();
if(dependencies.some(x=>/speech-rule-engine|mj-context-menu|mhchemparser/.test(x)))throw new Error('Unexpected renderer dependency');
await writeFile(resolve(target,'manifest.json'),JSON.stringify({mathjax:'4.1.3',font:'mathjax-tex@4.1.3',esbuild:'0.25.12',
  sha256:createHash('sha256').update(body).digest('hex'),bytes:body.length,inputs:dependencies},null,2)+'\n');
console.log(JSON.stringify({bytes:body.length,inputs:dependencies.length,sha256:createHash('sha256').update(body).digest('hex')}));
