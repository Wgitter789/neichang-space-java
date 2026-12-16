import {defineConfig,mergeConfig} from 'vite';
import base from './vite.config';

// Anonymous local scene preview; the model is fetched from the deployed server.
export default mergeConfig(base,defineConfig({server:{
  host:'127.0.0.1',port:5198,strictPort:true,
  proxy:{'/island/manor.glb':{target:'https://amoksezwork.site',changeOrigin:true,secure:true}},
}}));
