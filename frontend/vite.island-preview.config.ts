import {defineConfig,mergeConfig} from 'vite';
import base from './vite.config.ts';
import {resolve} from 'node:path';
import {mkdirSync,writeFileSync} from 'node:fs';
const files=new Set(['sunny-day.png','cloudy-day.png','lightRain-sunset.png','afterRain-day.png','sunny-night.png','compact.png','ui-desktop.jpg','ui-mobile.jpg','report.json']);
export default mergeConfig(base,defineConfig({
  server:{host:'127.0.0.1',port:5190,strictPort:true},
  build:{outDir:'../.local/lib-manor-stage1/build',rollupOptions:{input:resolve(import.meta.dirname,'island-preview.html')}},
  plugins:[{name:'island-local-acceptance',configureServer(server){server.middlewares.use('/__island_acceptance',async(req,res)=>{
    const name=new URL(req.url??'/', 'http://localhost').searchParams.get('name');
    if(req.method!=='POST'||!name||!files.has(name)){res.statusCode=404;res.end();return;}
    if(req.headers.origin&&new URL(req.headers.origin).host!==req.headers.host){res.statusCode=403;res.end();return;}
    const chunks:Buffer[]=[];let size=0;for await(const c of req){size+=c.length;if(size>15_000_000){res.statusCode=413;res.end();return;}chunks.push(Buffer.from(c));}
    const dir=resolve(import.meta.dirname,'../docs/qa/lib-manor-stage1');mkdirSync(dir,{recursive:true});writeFileSync(resolve(dir,name),Buffer.concat(chunks));res.end('saved');
  });}}]
}));
