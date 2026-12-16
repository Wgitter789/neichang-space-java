import test from 'node:test';
import assert from 'node:assert/strict';
import * as T from 'three';
import {SceneResources,registerRenderer,rendererDiagnostics} from '../src/island/sceneResources.ts';
import {resolveEnvironment,weatherPresets,timePresets} from '../src/island/environmentConfig.ts';

test('island disposal includes smoke sprites, shared textures, skeleton bone textures and shadow targets exactly once',()=>{
  const root=new T.Group(),owner=new SceneResources(),events={geometry:0,material:0,texture:0,image:0,bone:0,shadow:0};
  const geometry=new T.BoxGeometry(),texture=new T.Texture({close(){events.image++;}}),material=new T.MeshStandardMaterial({map:texture});
  geometry.addEventListener('dispose',()=>events.geometry++);material.addEventListener('dispose',()=>events.material++);texture.addEventListener('dispose',()=>events.texture++);
  const orphan=new T.Mesh(geometry,material);root.add(orphan,new T.Mesh(geometry,material));
  const smokeMaterial=new T.SpriteMaterial({map:texture});let smokeDisposed=0;smokeMaterial.addEventListener('dispose',()=>smokeDisposed++);root.add(new T.Sprite(smokeMaterial));
  const skeleton=new T.Skeleton([new T.Bone()]);skeleton.computeBoneTexture();skeleton.boneTexture.addEventListener('dispose',()=>events.bone++);
  const skin=new T.SkinnedMesh(geometry,material);skin.bind(skeleton);root.add(skin);
  const light=new T.DirectionalLight();light.shadow.map=new T.WebGLRenderTarget(4,4);light.shadow.map.addEventListener('dispose',()=>events.shadow++);root.add(light);
  owner.track(root);orphan.removeFromParent();owner.track(root);owner.dispose();owner.dispose();
  assert.deepEqual(events,{geometry:1,material:1,texture:1,image:1,bone:1,shadow:1});assert.equal(smokeDisposed,1);assert.equal(skeleton.boneTexture,null);
});
test('a removed batching source is retained by its resource owner for cleanup',()=>{
  const root=new T.Group(),g=new T.BufferGeometry(),m=new T.MeshBasicMaterial();root.add(new T.Mesh(g,m));let count=0;g.addEventListener('dispose',()=>count++);
  const owner=new SceneResources();owner.track(root);root.clear();owner.dispose();assert.equal(count,1);
});
test('renderer ownership is instance scoped and releasing twice cannot hide another renderer',()=>{
  const before=rendererDiagnostics().activeRenderers,a=registerRenderer(),b=registerRenderer();assert.equal(rendererDiagnostics().activeRenderers,before+2);a.release();a.release();assert.equal(rendererDiagnostics().activeRenderers,before+1);b.release();assert.equal(rendererDiagnostics().activeRenderers,before);
});
test('all 12 environment combinations are reusable and do not mutate shared presets',()=>{
  const before=JSON.stringify({weatherPresets,timePresets});
  for(const weather of Object.keys(weatherPresets))for(const timeOfDay of Object.keys(timePresets)){
    const c=resolveEnvironment({weather,timeOfDay});for(const v of Object.values(c).flat())assert.ok(Number.isFinite(v));assert.ok(c.light>0&&c.ambient>0);if(weather!=='lightRain')assert.equal(c.rain,0);if(timeOfDay!=='night')assert.equal(c.stars,0);c.skyTop[0]=99;
  }
  assert.equal(JSON.stringify({weatherPresets,timePresets}),before);
});
