import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {growthKey,growthGroups,isVisibleInScene} from '../src/island/growth.ts';
import {Group,Mesh} from 'three';
const bytes=readFileSync(new URL('../public/island/manor.glb',import.meta.url));
const gltf=JSON.parse(bytes.subarray(20,20+bytes.readUInt32LE(12)).toString());
const meshes=[];
function visit(index,module='',path=''){
  const node=gltf.nodes[index];module=node.extras?.module_id??module;path+='/'+node.name;
  if(node.mesh!==undefined)meshes.push({name:node.name,module,key:growthKey(module,path)});
  for(const child of node.children??[])visit(child,module,path);
}
for(const root of gltf.scenes[gltf.scene??0].nodes)visit(root);
test('real accepted model has only one complete oak, terrain and water in initial island',()=>{
  const visible=meshes.filter(m=>m.key==='Island');
  assert.deepEqual([...new Set(visible.map(m=>m.module))].sort(),['Clouds','Terrain','Trees','Water']);
  const tree=visible.filter(m=>m.module==='Trees');assert.ok(tree.some(m=>m.name.includes('trunk')));assert.ok(tree.some(m=>m.name.includes('crown')));
  assert.ok(tree.every(m=>m.name.startsWith('Old garden oak')));
  assert.ok(visible.some(m=>/Turquoise winding stream/.test(m.name)));
});
test('every milestone adds actual existing geometry and all level20 content is accounted for',()=>{
  assert.equal(growthGroups.length,20);for(const key of growthGroups)assert.ok(meshes.some(m=>m.key===key),'empty milestone '+key);
  assert.ok(meshes.every(m=>growthGroups.includes(m.key)));
  for(const module of ['Animals','MainHouse','Windmill','Fences','Bridges','Flowers','Paths','Props','GroundCover'])assert.ok(meshes.filter(m=>m.module===module).every(m=>m.key!=='Island'));
  for(const [key,pattern] of [['Chicken01',/Chicken_01/],['Chicken02',/Chicken_02/],['Dog',/Dog/]])assert.ok(meshes.filter(m=>m.key===key).every(m=>pattern.test(m.name)));
});
test('hidden animal descendants are excluded from interaction even if child mesh remains visible',()=>{
  const root=new Group(),animal=new Group(),mesh=new Mesh();root.add(animal);animal.add(mesh);assert.equal(isVisibleInScene(mesh),true);animal.visible=false;assert.equal(isVisibleInScene(mesh),false);animal.visible=true;assert.equal(isVisibleInScene(mesh),true);
});
