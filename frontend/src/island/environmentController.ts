import * as T from 'three';
import { resolveEnvironment, type EnvironmentConfig, type RGB } from './environmentConfig';
export class EnvironmentController {
  config:EnvironmentConfig={weather:'sunny',timeOfDay:'day'};
  private target=resolveEnvironment(this.config); private now=structuredClone(this.target);
  private rain:T.LineSegments;private stars:T.Points;private extraClouds:T.Object3D[]=[];
  private materials:{m:T.MeshStandardMaterial;roughness:number;color:T.Color;water:boolean;wettable:boolean;window:boolean}[]=[];
  private clock=0; private key:T.DirectionalLight;private fill:T.DirectionalLight;private ambient:T.HemisphereLight;private warm:T.PointLight[]=[];
  unlocked:Set<string>|undefined;
  constructor(private scene:T.Scene,root:T.Object3D,private host:HTMLElement,private renderer:T.WebGLRenderer){
    this.ambient=new T.HemisphereLight(0xdce9ff,0x938264,1.9);scene.add(this.ambient);
    this.key=new T.DirectionalLight(0xffdfb5,3.1);this.key.position.set(-12,22,9);this.key.castShadow=true;this.key.shadow.mapSize.set(2048,2048);
    Object.assign(this.key.shadow.camera,{left:-16,right:16,top:16,bottom:-16,near:1,far:65});this.key.shadow.normalBias=.025;this.key.shadow.bias=-.0002;this.key.shadow.radius=3;scene.add(this.key);
    this.fill=new T.DirectionalLight(0xb7d3ed,.8);this.fill.position.set(12,8,-10);scene.add(this.fill);
    for(const p of [[-2,1.8,3.5],[.8,1.4,1.1],[5.3,1.7,.7]]){const l=new T.PointLight(0xffb860,0,3.5,2);l.position.fromArray(p);scene.add(l);this.warm.push(l);}
    const seen=new Set<string>();root.traverse(o=>{if(o instanceof T.Mesh){
      for(const m of Array.isArray(o.material)?o.material:[o.material])if(m instanceof T.MeshStandardMaterial&&!seen.has(m.uuid)){
        seen.add(m.uuid);const water=['water','waterlight'].includes(m.name),window=m.name==='windowglow';
        this.materials.push({m,roughness:m.roughness,color:m.color.clone(),water,window,wettable:water||/grass|leaf|ground|moss|meadow/.test(m.name)});
      }
    }});
    const template=root.getObjectByName('Cloud_drift_00')??root.getObjectByName('Cloud drift 00');
    if(template)for(const [i,p] of [[-14,1.3,-5],[14,.5,-7]].entries()){
      const c=template.clone();c.name='WeatherCloud'+i;c.position.fromArray(p);c.scale.set(1.25,1.12,1.1);scene.add(c);this.extraClouds.push(c);
    }
    const count=220,positions=new Float32Array(count*6);
    for(let i=0;i<count;i++){const x=(Math.random()-.5)*26,y=Math.random()*12+.7,z=(Math.random()-.5)*20;positions.set([x,y,z,x-.025,y-.24,z],i*6);}
    const g=new T.BufferGeometry();g.setAttribute('position',new T.BufferAttribute(positions,3));
    this.rain=new T.LineSegments(g,new T.LineBasicMaterial({color:0xc9e7f2,transparent:true,opacity:0,depthWrite:false}));this.rain.frustumCulled=false;scene.add(this.rain);
    const points=new Float32Array(130*3);for(let i=0;i<130;i++){const theta=Math.random()*Math.PI*2,r=45;points.set([Math.cos(theta)*r,10+Math.random()*28,Math.sin(theta)*r],i*3);}
    const sg=new T.BufferGeometry();sg.setAttribute('position',new T.BufferAttribute(points,3));
    this.stars=new T.Points(sg,new T.PointsMaterial({color:0xe5edff,size:.075,transparent:true,opacity:0,depthWrite:false}));scene.add(this.stars);
    scene.fog=new T.Fog(0xdce8ed,55,140);this.update(10);
  }
  set(config:EnvironmentConfig){this.config={...config};this.target=resolveEnvironment(config);}
  update(dt:number,paused=false){
    this.clock+=dt;const a=1-Math.exp(-dt*2.3),cur=this.now,target=this.target;
    for(const k of Object.keys(target) as (keyof typeof target)[]){
      if(Array.isArray(cur[k])){const c=cur[k] as RGB,t=target[k] as RGB;for(let i=0;i<3;i++)c[i]+=(t[i]-c[i])*a;}
      else (cur[k] as number)+=((target[k] as number)-(cur[k] as number))*a;
    }
    const color=(v:RGB)=>new T.Color().setRGB(...v,T.SRGBColorSpace);
    const top=color(cur.skyTop),bottom=color(cur.skyBottom);
    this.host.style.setProperty('--sky-top','#'+top.getHexString());this.host.style.setProperty('--sky-bottom','#'+bottom.getHexString());
    this.host.parentElement?.style.setProperty('--sky-top','#'+top.getHexString());this.host.parentElement?.style.setProperty('--sky-bottom','#'+bottom.getHexString());
    (this.scene.fog as T.Fog).color.copy(bottom);
    this.key.color.copy(color(cur.key));this.key.intensity=cur.light;this.key.position.fromArray(cur.keyPosition);
    this.ambient.intensity=cur.ambient;this.fill.intensity=cur.ambient*.38;
    this.ambient.color.set(this.config.timeOfDay==='night'?0xbacbf0:0xdce9ff);
    this.ambient.groundColor.set(this.config.timeOfDay==='night'?0x747693:0x938264);
    this.warm.forEach((l,i)=>{l.intensity=(!this.unlocked||this.unlocked.has(i<2?'MainHouse':'FinishingTouches'))?Math.max(0,cur.window-.65)*.6:0;});
    for(const {m,roughness,color:base,water,window,wettable} of this.materials){
      if(window)m.emissiveIntensity=cur.window;
      if(wettable){m.roughness=Math.max(water?.15:.43,roughness-cur.wetness*(water?.22:.12));m.color.copy(base).multiplyScalar(1-cur.wetness*.025);}
    }
    for(const c of this.extraClouds){c.visible=cur.cloud>.03;c.scale.setScalar(.65+cur.cloud*.55);}
    const mat=this.rain.material as T.LineBasicMaterial;mat.opacity=cur.rain;this.rain.visible=cur.rain>.005;
    if(this.rain.visible&&!paused){const p=this.rain.geometry.attributes.position;for(let i=0;i<p.count;i+=2){let y=p.getY(i)-dt*3.5;if(y<.75)y=12.5;p.setY(i,y);p.setY(i+1,y-.24);}p.needsUpdate=true;}
    (this.stars.material as T.PointsMaterial).opacity=cur.stars*.85;this.stars.visible=cur.stars>.01;
    if(Math.abs(cur.light-target.light)>.001||cur.keyPosition.some((v,i)=>Math.abs(v-target.keyPosition[i])>.001))this.renderer.shadowMap.needsUpdate=true;
  }
  get wind(){return this.now.wind;}
  get status(){return {rain:this.rain.visible,stars:this.stars.visible,wetness:this.now.wetness,extraClouds:this.extraClouds.filter(x=>x.visible).length,window:this.now.window,windowMaterials:this.materials.filter(x=>x.window).map(x=>({name:x.m.name,intensity:x.m.emissiveIntensity}))};}
}
