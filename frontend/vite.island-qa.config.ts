// Local acceptance only: real QA API; never included in the production build.
import {defineConfig,mergeConfig} from 'vite';
import base from './vite.config.ts';
import {resolve} from 'node:path';
import {mkdirSync,writeFileSync} from 'node:fs';
const files=new Set(['manor.jpg','admin.jpg','reader.jpg','mobile.jpg','level1.jpg','level20.jpg','report.json']);
export default mergeConfig(base,defineConfig({
  server:{host:'127.0.0.1',port:5192,strictPort:true,proxy:{'/api':'http://127.0.0.1:8082'}},
  plugins:[{name:'island-integration-acceptance',configureServer(server){server.middlewares.use('/__manor_acceptance',async(req,res)=>{
    const name=new URL(req.url??'/','http://localhost').searchParams.get('name');
    if(req.method!=='POST'||!name||!files.has(name)){res.statusCode=404;res.end();return;}
    if(req.headers.origin&&new URL(req.headers.origin).host!==req.headers.host){res.statusCode=403;res.end();return;}
    const chunks:Buffer[]=[];let size=0;for await(const c of req){size+=c.length;if(size>15_000_000){res.statusCode=413;res.end();return;}chunks.push(Buffer.from(c));}
    const dir=resolve(import.meta.dirname,'../.local/lib-manor-stage2/screenshots');mkdirSync(dir,{recursive:true});writeFileSync(resolve(dir,name),Buffer.concat(chunks));res.end('saved');
  });}}]
}));
