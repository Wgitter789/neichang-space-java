import { Bone, Object3D, Quaternion, Vector3 } from 'three';
import {isVisibleInScene} from './growth';
export type AnimalState = 'idle' | 'wagTail' | 'lookAround' | 'peck' | 'preen';
export class AnimalSchedule {
  state: AnimalState = 'idle'; elapsed = 0; duration: number; private seed: number;
  constructor(public species:'dog'|'chicken', seed:number, delay:number) {this.seed=seed;this.duration=delay;}
  private random(){this.seed=(1664525*this.seed+1013904223)>>>0;return this.seed/4294967296;}
  tick(dt:number){
    this.elapsed+=dt;
    if(this.elapsed>=this.duration){
      this.elapsed=0;
      if(this.state==='idle'){
        const options:AnimalState[]=this.species==='dog'?['wagTail','lookAround']:['peck','lookAround','preen'];
        this.state=options[Math.floor(this.random()*options.length)];this.duration=2.6+this.random()*2.4;
      } else {this.state='idle';this.duration=3.5+this.random()*6;}
    }
    return this.state;
  }
  get envelope(){return Math.sin(Math.PI*Math.min(1,this.elapsed/this.duration))**2;}
}
export class AnimalAnimationController {
  private animals: {name:string; body:Bone; head:Bone; tail?:Bone; headRest:Quaternion; tailRest?:Quaternion; schedule:AnimalSchedule; phase:number}[]=[];
  enabled=true; private time=0;private x=new Vector3(1,0,0);private y=new Vector3(0,1,0);private z=new Vector3(0,0,1);private q=new Quaternion();
  constructor(root:Object3D){
    ['Dog','Chicken_01','Chicken_02'].forEach((name,i)=>{
      const body=root.getObjectByName(name+'_Body') as Bone,head=root.getObjectByName(name+'_Head') as Bone,tail=root.getObjectByName(name+'_Tail') as Bone|undefined;
      if(!body?.isBone||!head?.isBone)throw new Error('缺少动物骨骼：'+name);
      this.animals.push({name,body,head,tail,headRest:head.quaternion.clone(),tailRest:tail?.quaternion.clone(),schedule:new AnimalSchedule(i===0?'dog':'chicken',17+i*913,1.2+i*2.1),phase:i*2.3});
    });
  }
  update(dt:number){
    if(!this.enabled)return;this.time+=dt;
    for(const a of this.animals){
      if(!isVisibleInScene(a.body))continue;
      const state=a.schedule.tick(dt), e=a.schedule.envelope, t=this.time+a.phase;
      a.body.scale.set(1+.007*Math.sin(t*2),1,1+.005*Math.sin(t*2));
      let pitch=0,yaw=0,roll=0;
      if(state==='lookAround')yaw=.13*Math.sin(a.schedule.elapsed*1.2)*e;
      if(state==='peck')pitch=.28*Math.max(0,Math.sin(a.schedule.elapsed*4))**3*e;
      if(state==='preen'){pitch=.07*e;yaw=.12*e;roll=.06*Math.sin(t*2)*e;}
      a.head.quaternion.copy(a.headRest).multiply(this.q.setFromAxisAngle(this.x,pitch)).multiply(this.q.setFromAxisAngle(this.y,yaw)).multiply(this.q.setFromAxisAngle(this.z,roll));
      if(a.tail&&a.tailRest)a.tail.quaternion.copy(a.tailRest).multiply(this.q.setFromAxisAngle(this.z,state==='wagTail'?.22*Math.sin(t*7)*e:0));
    }
  }
  get states(){return Object.fromEntries(this.animals.map(a=>[a.name,a.schedule.state]));}
  get count(){return this.animals.length;}
  get pose(){return Object.fromEntries(this.animals.map(a=>[a.name,{head:a.head.quaternion.toArray(),body:a.body.scale.toArray(),tail:a.tail?.quaternion.toArray()}]));}
}
