import * as T from 'three';
import { OrbitControls } from 'three/addons/controls/OrbitControls.js';
import { GLTFLoader } from 'three/addons/loaders/GLTFLoader.js';
import { mergeGeometries } from 'three/addons/utils/BufferGeometryUtils.js';
import { AnimalAnimationController } from './animalAnimationController';
import { EnvironmentController } from './environmentController';
import type {EnvironmentConfig} from './environmentConfig';
import {MeadowNavigation,AnimalLocomotion,LivingEnvironment} from './livingEnvironment';
import {SceneResources,registerRenderer,rendererDiagnostics} from './sceneResources';
import type {IslandSceneOptions} from './types';
import {objectGrowthKey,isVisibleInScene} from './growth';
import {manorModel} from './modelAsset';
import {readModelResponse} from './modelTransfer';

// Merge by material and module, preserving independently animated objects.
function batchStatic(root:T.Object3D){
  root.updateMatrixWorld(true);const batches=new Map<string,{material:T.Material;geometries:T.BufferGeometry[];sources:string[]}>();const remove:T.Mesh[]=[];
  root.traverse(o=>{
    if(!(o instanceof T.Mesh)||o instanceof T.SkinnedMesh||Array.isArray(o.material))return;
    let p:T.Object3D|null=o, module='Island',dynamic=false;
    while(p&&p!==root){
      if(/Cloud|Dog|Chicken|Water|Windmill_Rotor|glint|ripple/i.test(p.name))dynamic=true;
      if(p.userData.module_id)module=p.userData.module_id;
      p=p.parent;
    }
    if(dynamic)return;
    const g=o.geometry.clone();g.applyMatrix4(o.matrixWorld);g.deleteAttribute('tangent');
    const unlock=o.userData.unlock;
    const key=module+':'+unlock+':'+o.material.uuid+':'+Object.keys(g.attributes).sort().join(',')+':'+!!g.index;
    if(!batches.has(key))batches.set(key,{material:o.material,geometries:[],sources:[]});
    batches.get(key)!.geometries.push(g);batches.get(key)!.sources.push(o.name);remove.push(o);
  });
  const container=new T.Group();container.name='StaticModuleBatches';
  for(const [key,b] of batches){const geometry=mergeGeometries(b.geometries);if(!geometry)continue;const m=new T.Mesh(geometry,b.material);m.name=key.split(':')[0];m.userData.unlock=key.split(':')[1];m.userData.sourceObjects=b.sources;m.castShadow=true;m.receiveShadow=true;container.add(m);for(const g of b.geometries)g.dispose();}
  for(const o of remove){o.removeFromParent();}
  // Exported root is identity; baked geometries are in scene world coordinates.
  return container;
}
export async function createIslandScene(host:HTMLElement,options:IslandSceneOptions){
  const {signal,onProgress}=options;
  signal.throwIfAborted();
  const scene=new T.Scene(),resources=new SceneResources();
  const renderer=new T.WebGLRenderer({antialias:true,alpha:true,powerPreference:'high-performance',preserveDrawingBuffer:true});
  const registration=registerRenderer();
  renderer.setPixelRatio(Math.min(devicePixelRatio,1.6));renderer.outputColorSpace=T.SRGBColorSpace;
  renderer.toneMapping=T.ACESFilmicToneMapping;renderer.toneMappingExposure=1.15;
  renderer.shadowMap.enabled=true;renderer.shadowMap.type=T.PCFShadowMap;renderer.shadowMap.autoUpdate=false;renderer.shadowMap.needsUpdate=true;
  const canvas=renderer.domElement;canvas.setAttribute('aria-label','Lib庄园三维场景，可旋转缩放并拖放动物');host.appendChild(canvas);
  const camera=new T.PerspectiveCamera(36,1,.1,180);camera.position.set(22,21,30);
  const controls=new OrbitControls(camera,canvas);controls.target.set(0,.6,0);controls.enableDamping=true;
  controls.minDistance=8;controls.maxDistance=72;controls.maxPolarAngle=Math.PI*.48;controls.minPolarAngle=.18;
  controls.autoRotate=false;controls.autoRotateSpeed=.18;controls.enablePan=false;
  let disposed=false,frame=0,paused=false,level:number|undefined,last=performance.now(),elapsed=0,frames=0,sample=0;
  let navigation:MeadowNavigation|undefined,locomotion:AnimalLocomotion|undefined;
  let width=0,height=0;
  const resize=()=>{if(disposed)return;width=host.clientWidth;height=host.clientHeight;if(width<1||height<1)return;renderer.setSize(width,height,false);camera.aspect=width/height;camera.zoom=Math.min(1,camera.aspect/1.1);camera.updateProjectionMatrix();};
  const observer=new ResizeObserver(resize);observer.observe(host);resize();
  const lost=(event:Event)=>{event.preventDefault();dispose();options.onContextLost();};
  canvas.addEventListener('webglcontextlost',lost);
  const visibility=()=>{last=performance.now();};document.addEventListener('visibilitychange',visibility);
  function dispose(){
    if(disposed)return;disposed=true;cancelAnimationFrame(frame);observer.disconnect();
    signal.removeEventListener('abort',dispose);canvas.removeEventListener('webglcontextlost',lost);document.removeEventListener('visibilitychange',visibility);
    if(locomotion)locomotion.dispose();else navigation?.dispose();controls.dispose();
    resources.track(scene);resources.dispose();scene.clear();renderer.renderLists.dispose();renderer.dispose();renderer.forceContextLoss();canvas.remove();registration.release();
  }
  signal.addEventListener('abort',dispose,{once:true});
  try{
    const response=await fetch(options.modelUrl,{signal});if(!response.ok)throw new Error('模型加载失败 HTTP '+response.status);
    const buffer=await readModelResponse(response,signal,onProgress,options.modelUrl===manorModel.url?manorModel.bytes:undefined);
    signal.throwIfAborted();onProgress(.88,{phase:'prepare',receivedBytes:buffer.byteLength,totalBytes:buffer.byteLength});
    const gltf=await new GLTFLoader().parseAsync(buffer,new URL('.',new URL(options.modelUrl,location.href)).href);
    // Parsing cannot be cancelled. Dispose its late result even if the component has left.
    if(disposed||signal.aborted){const late=new SceneResources();late.track(gltf.scene);late.dispose();throw new DOMException('场景已卸载','AbortError');}
    const model=gltf.scene;resources.track(model);scene.add(model);
    model.traverse(o=>{if(o instanceof T.Mesh){o.userData.unlock=objectGrowthKey(o);o.castShadow=true;o.receiveShadow=true;if(o instanceof T.SkinnedMesh)o.frustumCulled=false;}});
    navigation=new MeadowNavigation(model);
    const living=new LivingEnvironment(model,scene);const batch=batchStatic(model);scene.add(batch);resources.track(batch);
    locomotion=new AnimalLocomotion(model,scene,camera,canvas,controls,navigation,()=>renderer.shadowMap.needsUpdate=true);
    const animals=new AnimalAnimationController(model),environment=new EnvironmentController(scene,scene,host,renderer);resources.track(scene);
    const clouds:T.Object3D[]=[];model.traverse(o=>{if(/^Cloud_drift_\d|^Cloud drift \d|^Cloud_Ecology_\d\d$/.test(o.name))clouds.push(o);});
    const bases=clouds.map(o=>o.position.clone());const rotor=model.getObjectByName('Windmill_Rotor'),rotorRest=rotor?.quaternion.clone(),axis=new T.Vector3(0,0,1),q=new T.Quaternion();
    const glints:T.Object3D[]=[];model.traverse(o=>{if(/Soft_water_glint|Soft water glint|Waterfall_painted_streak|Waterfall painted streak/.test(o.name))glints.push(o);});const waterBases=glints.map(o=>o.position.clone());
    const metrics={fps:0,drawCalls:0,triangles:0,animals:3,clouds:clouds.length,frames:0};
    const render=()=>{
      if(disposed)return;frame=requestAnimationFrame(render);const now=performance.now(),rawDt=(now-last)/1000,dt=Math.min(rawDt,.05);last=now;
      if(document.hidden||width<1||height<1)return;
      environment.update(dt,paused);living.update(dt,paused);locomotion!.update(dt,paused);
      if(!paused){elapsed+=dt;animals.update(dt);clouds.forEach((o,i)=>{o.position.copy(bases[i]);o.position.x+=.16*Math.sin(elapsed*.055+i);o.position.z+=.06*Math.sin(elapsed*.04+i*2);});
        if(rotor&&rotorRest)rotor.quaternion.copy(rotorRest).multiply(q.setFromAxisAngle(axis,-elapsed*.14*environment.wind));
        if(living.waterEnabled)glints.forEach((o,i)=>{o.position.copy(waterBases[i]);if(/Waterfall/.test(o.name))o.position.y-=.09*(.5+.5*Math.sin(elapsed*1.6+i));else o.position.z+=.06*Math.sin(elapsed*.7+i);});
      }
      const auto=controls.autoRotate;controls.autoRotate=auto&&!paused;controls.update();controls.autoRotate=auto;
      renderer.render(scene,camera);metrics.frames++;frames++;sample+=rawDt;if(sample>=1){Object.assign(metrics,{fps:Math.round(frames/sample),drawCalls:renderer.info.render.calls,triangles:renderer.info.render.triangles});sample=0;frames=0;}
    };render();onProgress(1);
    return {
      dispose,
      setEnvironment:(config:EnvironmentConfig)=>environment.set(config),
      setAutoRotate:(v:boolean)=>{controls.autoRotate=v;},setPaused:(v:boolean)=>{paused=v;},
      setInteractive:(v:boolean)=>{locomotion!.setInteractive(v);controls.enabled=v;},
      setRoaming:(v:boolean)=>{locomotion!.roaming=v;},setSmoke:(v:boolean)=>{living.smokeEnabled=v;},setWaterFlow:(v:boolean)=>{living.waterEnabled=v;},
      setLevel:(v:number|undefined,unlocked?:string[])=>{
        level=Number.isInteger(v)&&v!>0?v:undefined;const keys=unlocked?new Set(unlocked):undefined;
        for(const root of [model,batch])root.traverse(o=>{if(o.userData.unlock)o.visible=!keys||keys.has(o.userData.unlock);});
        for(const [name,key] of [['Dog','Dog'],['Chicken_01','Chicken01'],['Chicken_02','Chicken02']]){const animal=model.getObjectByName(name);if(animal)animal.visible=!keys||keys.has(key);}
        navigation!.unlocked=keys;environment.unlocked=keys;locomotion!.growthChanged();living.houseUnlocked=!keys||keys.has('MainHouse');renderer.shadowMap.needsUpdate=true;
      },
      view:(type:'island'|'animals')=>{if(type==='animals'){camera.position.set(2.4,7,14);controls.target.set(-3.25,.6,5.7);controls.minDistance=2.2;}else{camera.position.set(22,21,30);controls.target.set(0,.6,0);controls.minDistance=8;}controls.update();},
      inspect:()=>({...metrics,...rendererDiagnostics(),rendererId:registration.id,level:level??null,growthApplied:level!==undefined,visibleGrowth:[...new Set([...model.children,...batch.children].flatMap(o=>{const keys:string[]=[];o.traverse(m=>{if(m instanceof T.Mesh&&isVisibleInScene(m))keys.push(m.userData.unlock);});return keys;}))],config:environment.config,environment:environment.status,animalStates:animals.states,animalPoses:animals.pose,locomotion:locomotion!.status,elapsed,size:{width,height},interactive:controls.enabled}),
      capture:()=>{const out=document.createElement('canvas');out.width=canvas.width;out.height=canvas.height;const c=out.getContext('2d')!,style=getComputedStyle(host),g=c.createLinearGradient(0,0,out.width*.3,out.height);g.addColorStop(0,style.getPropertyValue('--sky-top').trim());g.addColorStop(1,style.getPropertyValue('--sky-bottom').trim());c.fillStyle=g;c.fillRect(0,0,out.width,out.height);c.drawImage(canvas,0,0);return out.toDataURL('image/png');}
    };
  }catch(error){dispose();throw error;}
}
