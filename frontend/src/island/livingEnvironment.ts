import * as T from 'three';
import {isVisibleInScene} from './growth';

/** Existing meadow geometry is the sole placement surface. */
export class MeadowNavigation {
  ground:T.Mesh;water:T.Mesh[]=[];blocks:{bounds:T.Box3;key:string}[]=[];unlocked:Set<string>|undefined;
  private ray=new T.Raycaster();private down=new T.Vector3(0,-1,0);
  constructor(root:T.Object3D){
    root.updateMatrixWorld(true);
    const source=root.getObjectByName('Sculpted_meadow_surface')??root.getObjectByName('Sculpted meadow surface');
    if(!(source instanceof T.Mesh))throw new Error('缺少可行走草地');
    const clone=(m:T.Mesh)=>{const c=new T.Mesh(m.geometry.clone().applyMatrix4(m.matrixWorld),new T.MeshBasicMaterial({side:T.DoubleSide}));c.updateMatrixWorld();return c;};
    this.ground=clone(source);
    root.traverse(o=>{if(o instanceof T.Mesh){
      if(/Turquoise.winding.stream/.test(o.name))this.water.push(clone(o));
      if(/fence|trunk|Rounded.sandstone.foundation|Windmill.*wall|lantern.*post|Garden.bench|Bridge.*deck/i.test(o.name))this.blocks.push({bounds:new T.Box3().setFromObject(o),key:o.userData.unlock});
    }});
    for(const n of ['MainHouse','Windmill']){const o=root.getObjectByName(n);if(o&&n==='MainHouse')this.blocks.push({bounds:new T.Box3().setFromObject(o),key:n});}
  }
  sample(x:number,z:number,r=.25):T.Vector3|null{
    let center:T.Vector3|null=null;
    for(const [dx,dz] of [[0,0],[r,0],[-r,0],[0,r],[0,-r]]){
      const origin=new T.Vector3(x+dx,30,z+dz);this.ray.set(origin,this.down);
      const hit=this.ray.intersectObject(this.ground,false)[0];if(!hit)return null;
      if(!center)center=hit.point.clone();
      if(Math.abs(hit.point.y-center.y)>.18)return null;
      if(this.ray.intersectObjects(this.water,false).some(h=>h.point.y>hit.point.y-.15))return null;
      if(this.blocks.some(({bounds:b,key})=>(!this.unlocked||this.unlocked.has(key))&&origin.x>b.min.x-.12&&origin.x<b.max.x+.12&&origin.z>b.min.z-.12&&origin.z<b.max.z+.12))return null;
    }
    return center!.add(new T.Vector3(0,.018,0));
  }
  segment(a:T.Vector3,b:T.Vector3,r:number){const steps=Math.ceil(a.distanceTo(b)/.12);for(let i=1;i<=steps;i++)if(!this.sample(T.MathUtils.lerp(a.x,b.x,i/steps),T.MathUtils.lerp(a.z,b.z,i/steps),r))return false;return true;}
  dispose(){for(const o of [this.ground,...this.water]){o.geometry.dispose();(o.material as T.Material).dispose();}}
}

export class AnimalLocomotion {
  roaming=true;dragging=false;selected:string|null=null;
  private interactive=true;
  setInteractive(value:boolean){if(!value)this.finish(true);this.interactive=value;}
  private entries:{root:T.Object3D;home:T.Vector3;goal:T.Vector3|null;wait:number;radius:number;moving:boolean;phase:number;meshes:{mesh:T.SkinnedMesh;base:Float32Array;lo:number;hi:number}[]}[]=[];
  private ray=new T.Raycaster();private pointer=new T.Vector2();private start:T.Vector3|null=null;private active:ReturnType<AnimalLocomotion['entry']>|null=null;private pointerId=-1;
  private ring=new T.Mesh(new T.RingGeometry(.28,.33,40),new T.MeshBasicMaterial({color:0xe7c679,side:T.DoubleSide,depthWrite:false}));
  constructor(private root:T.Object3D,private scene:T.Scene,private camera:T.Camera,private canvas:HTMLCanvasElement,private controls:{enabled:boolean},public nav:MeadowNavigation,private shadow:()=>void){
    ['Dog','Chicken_01','Chicken_02'].forEach((name,i)=>{const o=root.getObjectByName(name)!;const meshes:{mesh:T.SkinnedMesh;base:Float32Array;lo:number;hi:number}[]=[];o.traverse(m=>{if(m instanceof T.SkinnedMesh){const p=m.geometry.attributes.position;const base=new Float32Array(p.array);let lo=Infinity,hi=-Infinity;for(let k=0;k<p.count;k++){lo=Math.min(lo,p.getY(k));hi=Math.max(hi,p.getY(k));}meshes.push({mesh:m,base,lo,hi});}});this.entries.push({root:o,home:o.getWorldPosition(new T.Vector3()),goal:null,wait:2+i*2.7,radius:i===0?.30:.21,moving:false,phase:i*2,meshes});});
    this.ring.rotation.x=-Math.PI/2;this.ring.visible=false;scene.add(this.ring);
    canvas.addEventListener('pointerdown',this.down,true);canvas.addEventListener('pointermove',this.move);canvas.addEventListener('pointerup',this.up);canvas.addEventListener('pointercancel',this.cancel);window.addEventListener('blur',this.cancel);
  }
  private entry(){return this.entries[0];}
  private cast(e:PointerEvent){const b=this.canvas.getBoundingClientRect();this.pointer.set((e.clientX-b.left)/b.width*2-1,-(e.clientY-b.top)/b.height*2+1);this.root.updateMatrixWorld(true);this.ray.setFromCamera(this.pointer,this.camera);}
  private down=(e:PointerEvent)=>{
    if(!this.interactive||e.button!==0)return;this.cast(e);const hit=this.ray.intersectObjects(this.entries.filter(a=>isVisibleInScene(a.root)).map(a=>a.root),true)[0];
    if(!hit){this.selected=null;this.ring.visible=false;return;}
    // Ignore animals hidden behind buildings or terrain.
    const occluder=this.ray.intersectObjects(this.scene.children,true).find(h=>h.object instanceof T.Mesh&&h.object!==this.ring&&isVisibleInScene(h.object));
    if(occluder&&occluder.distance<hit.distance-.06)return;
    const a=this.entries.find(a=>{let p:T.Object3D|null=hit.object;while(p){if(p===a.root)return true;p=p.parent;}return false;})!;
    e.stopImmediatePropagation();e.preventDefault();this.active=a;this.selected=a.root.name;this.dragging=true;this.pointerId=e.pointerId;this.start=a.root.getWorldPosition(new T.Vector3());a.goal=null;a.moving=false;this.controls.enabled=false;this.canvas.setPointerCapture(e.pointerId);this.canvas.style.cursor='grabbing';this.ring.visible=true;this.ring.position.copy(this.start).y+=.02;
  };
  private move=(e:PointerEvent)=>{
    if(!this.active||e.pointerId!==this.pointerId)return;this.cast(e);
    const hit=this.ray.intersectObject(this.nav.ground,false)[0];const point=hit&&this.nav.sample(hit.point.x,hit.point.z,this.active.radius);
    const valid=point&&this.entries.every(a=>a===this.active||!isVisibleInScene(a.root)||a.root.getWorldPosition(new T.Vector3()).distanceTo(point)>a.radius+this.active!.radius);
    (this.ring.material as T.MeshBasicMaterial).color.set(valid?0xe7c679:0xd16a58);
    if(valid&&point){this.active.root.position.copy(this.active.root.parent!.worldToLocal(point.clone()));this.ring.position.copy(point).y+=.025;this.shadow();}
  };
  private finish(revert:boolean){if(!this.active)return;if(revert&&this.start)this.active.root.position.copy(this.active.root.parent!.worldToLocal(this.start.clone()));this.active.home.copy(this.active.root.getWorldPosition(new T.Vector3()));this.active.wait=4;this.active.goal=null;if(this.canvas.hasPointerCapture(this.pointerId))this.canvas.releasePointerCapture(this.pointerId);this.active=null;this.dragging=false;this.controls.enabled=true;this.canvas.style.cursor='';this.shadow();}
  private up=(e:PointerEvent)=>{if(e.pointerId===this.pointerId)this.finish(false);};
  private cancel=()=>this.finish(true);
  growthChanged(){
    if(this.active&&!isVisibleInScene(this.active.root))this.finish(true);
    if(this.selected&&!isVisibleInScene(this.entries.find(a=>a.root.name===this.selected)!.root)){this.selected=null;this.ring.visible=false;}
    for(const a of this.entries){a.goal=null;if(!isVisibleInScene(a.root))continue;const p=a.root.getWorldPosition(new T.Vector3());if(this.nav.sample(p.x,p.z,a.radius))continue;
      search:for(let radius=.25;radius<4;radius+=.25)for(let i=0;i<16;i++){const t=i*Math.PI/8,point=this.nav.sample(p.x+Math.cos(t)*radius,p.z+Math.sin(t)*radius,a.radius);if(point){a.root.position.copy(a.root.parent!.worldToLocal(point.clone()));a.home.copy(point);break search;}}
    }
  }
  update(dt:number,paused:boolean){
    for(const a of this.entries){
      if(paused||this.active===a||!isVisibleInScene(a.root)){a.moving=false;continue;}
      const p=a.root.getWorldPosition(new T.Vector3());a.wait-=dt;
      if(this.roaming&&!a.goal&&a.wait<=0){for(let i=0;i<12;i++){const theta=Math.random()*Math.PI*2,d=.35+Math.random()*.8;const point=this.nav.sample(p.x+Math.sin(theta)*d,p.z+Math.cos(theta)*d,a.radius);if(point&&point.distanceTo(a.home)<2.4&&this.nav.segment(p,point,a.radius)){a.goal=point;break;}}a.wait=3+Math.random()*7;}
      a.moving=false;
      if(this.roaming&&a.goal){const dir=a.goal.clone().sub(p);dir.y=0;const distance=dir.length();if(distance<.035){a.goal=null;}else{
        dir.normalize();const next=p.clone().addScaledVector(dir,Math.min(distance,dt*.22));const ground=this.nav.sample(next.x,next.z,a.radius);
        if(!ground||this.entries.some(b=>b!==a&&isVisibleInScene(b.root)&&b.root.getWorldPosition(new T.Vector3()).distanceTo(ground)<a.radius+b.radius+.05)){a.goal=null;}else{a.root.position.copy(a.root.parent!.worldToLocal(ground));a.root.quaternion.slerp(new T.Quaternion().setFromAxisAngle(new T.Vector3(0,1,0),Math.atan2(dir.x,dir.z)),Math.min(1,dt*4));a.moving=true;this.shadow();}
      }}
      // Small alternating foot swings on existing skin geometry, no model replacement.
      a.phase+=dt*6;for(const {mesh,base,lo,hi} of a.meshes){const p=mesh.geometry.attributes.position,h=hi-lo;for(let i=0;i<p.count;i++){const x=base[i*3],y=base[i*3+1],z=base[i*3+2],weight=Math.max(0,1-(y-lo)/(h*.28));const step=a.moving?Math.sin(a.phase+(x>0?0:Math.PI)+(a.root.name==='Dog'&&z>0?Math.PI:0))*weight:0;p.setXYZ(i,x,y+Math.max(0,step)*h*.025,z+step*h*.035);}p.needsUpdate=true;}
    }
    if(this.selected){const a=this.entries.find(a=>a.root.name===this.selected)!;this.ring.position.copy(a.root.getWorldPosition(new T.Vector3())).y+=.025;}
  }
  get status(){return {selected:this.selected,dragging:this.dragging,animals:this.entries.map(a=>({name:a.root.name,position:a.root.getWorldPosition(new T.Vector3()).toArray(),walking:a.moving}))};}
  dispose(){this.finish(true);this.canvas.removeEventListener('pointerdown',this.down,true);this.canvas.removeEventListener('pointermove',this.move);this.canvas.removeEventListener('pointerup',this.up);this.canvas.removeEventListener('pointercancel',this.cancel);window.removeEventListener('blur',this.cancel);this.nav.dispose();}
}

export class LivingEnvironment {
  smokeEnabled=true;houseUnlocked=true;waterEnabled=true;private time={value:0};private puffs:T.Sprite[]=[];
  constructor(root:T.Object3D,scene:T.Scene){
    let chimney=new T.Box3();root.traverse(o=>{if(o instanceof T.Mesh&&/chimney/i.test(o.name))chimney.union(new T.Box3().setFromObject(o));});
    const source=chimney.isEmpty()?new T.Vector3(.5,7,-1):new T.Vector3((chimney.min.x+chimney.max.x)/2,chimney.max.y+.06,(chimney.min.z+chimney.max.z)/2);
    const canvas=document.createElement('canvas');canvas.width=64;canvas.height=64;const c=canvas.getContext('2d')!,gradient=c.createRadialGradient(32,32,0,32,32,32);gradient.addColorStop(0,'rgba(255,255,255,.55)');gradient.addColorStop(.5,'rgba(255,255,255,.3)');gradient.addColorStop(1,'rgba(255,255,255,0)');c.fillStyle=gradient;c.fillRect(0,0,64,64);const texture=new T.CanvasTexture(canvas);
    for(let i=0;i<12;i++){const p=new T.Sprite(new T.SpriteMaterial({map:texture,transparent:true,opacity:.2,depthWrite:false,color:0xf5f5ef}));p.name='Chimney_Smoke_'+i;p.userData.source=source;p.userData.phase=i/12;scene.add(p);this.puffs.push(p);}
    const seen=new Set<T.Material>();root.traverse(o=>{if(o instanceof T.Mesh)for(const m of Array.isArray(o.material)?o.material:[o.material])if(m instanceof T.MeshStandardMaterial&&['water','waterlight'].includes(m.name)&&!seen.has(m)){
      seen.add(m);m.onBeforeCompile=shader=>{shader.uniforms.flowTime=this.time;shader.vertexShader='varying vec3 vFlow;\n'+shader.vertexShader;shader.vertexShader=shader.vertexShader.replace('#include <begin_vertex>','#include <begin_vertex>\nvFlow=(modelMatrix*vec4(position,1.0)).xyz;');shader.fragmentShader='uniform float flowTime; varying vec3 vFlow;\n'+shader.fragmentShader;shader.fragmentShader=shader.fragmentShader.replace('#include <color_fragment>',`#include <color_fragment>
        float direction=mix(vFlow.z,-vFlow.y,1.0-step(.5,abs(normalize(cross(dFdx(vFlow),dFdy(vFlow))).y)));
        float wave=sin(direction*15.0-flowTime*2.8+sin(vFlow.x*9.0)*.7);
        float highlight=pow(max(0.0,wave),12.0)*.10;
        diffuseColor.rgb+=vec3(.55,.82,.83)*highlight;
      `);};m.customProgramCacheKey=()=> 'manor-flow-v1';m.needsUpdate=true;
    }});
  }
  update(dt:number,paused:boolean){if(!paused){if(this.waterEnabled)this.time.value+=dt;for(const p of this.puffs){p.userData.phase=(p.userData.phase+dt/10)%1;}}for(const p of this.puffs){const t=p.userData.phase,s=p.userData.source as T.Vector3;p.visible=this.smokeEnabled&&this.houseUnlocked;p.position.copy(s).add(new T.Vector3(t*.65+Math.sin(t*7)*.10,t*2.6,Math.sin(t*5)*.15));p.scale.setScalar(.23+t*.9);(p.material as T.SpriteMaterial).opacity=Math.sin(t*Math.PI)*.30;}}
}
