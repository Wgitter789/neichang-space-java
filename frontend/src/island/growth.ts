import type {Object3D} from 'three';
// These names are render groups. The server supplies the authorized unlocked list.
export const growthGroups=['Island','MeadowGrass','StreamPlants','SteppingPaths','MainHouse','GardenShrubs','FlowerBorders','Fences','Bridge','Dog','CherryTree','Chicken01','PottedGarden','Windmill','Chicken02','Grove','GardenFurnishings','WindowGarden','EdgeVines','FinishingTouches'] as const;
export function growthKey(module:string,path:string):string {
  const n=path.replaceAll('_',' ');
  if(module==='Animals')return /Chicken 01/.test(n)?'Chicken01':/Chicken 02/.test(n)?'Chicken02':'Dog';
  if(module==='Trees')return /Old garden oak/.test(n)?'Island':/Rose flowering tree/.test(n)?'CherryTree':/Garden shrub/.test(n)?'GardenShrubs':'Grove';
  if(module==='GroundCover'){
    if(/Cherry Petals|Root Moss/.test(n))return 'FinishingTouches';
    if(/Edge Vine|Trailing vine/.test(n))return 'EdgeVines';
    if(/Fern|Cattails|Reeds/.test(n))return 'StreamPlants';
    if(/Low Shrub/.test(n))return 'GardenShrubs';
    if(/Daisies/.test(n))return 'FlowerBorders';
    return 'MeadowGrass';
  }
  if(module==='Terrain')return /Trailing island root/.test(n)?'EdgeVines':/Spring source moss/.test(n)?'FinishingTouches':'Island';
  if(module==='MainHouse')return /Climbing rose|Flower box|Window box/.test(n)?'WindowGarden':'MainHouse';
  if(module==='Windmill')return 'Windmill';
  if(module==='Paths')return /Windmill garden path/.test(n)?'Windmill':'SteppingPaths';
  if(module==='Bridges')return 'Bridge';
  if(module==='Fences')return 'Fences';
  if(module==='Flowers')return 'FlowerBorders';
  if(module==='Props'){
    if(/Lantern|lantern/.test(n))return 'FinishingTouches';
    return /[Pp]ot|[Ww]atering|[Cc]rate/.test(n)?'PottedGarden':'GardenFurnishings';
  }
  if(module==='Clouds')return /Cloud Ecology/.test(n)?'FinishingTouches':'Island';
  return 'Island'; // Terrain, water, baseline sky and lighting.
}
export function objectGrowthKey(object:Object3D){
  let p:Object3D|null=object,module='Island';const names:string[]=[];
  while(p){names.push(p.name);if(p.userData.module_id)module=p.userData.module_id;p=p.parent;}
  return growthKey(module,names.join('/'));
}
export function isVisibleInScene(object:Object3D){let p:Object3D|null=object;while(p){if(!p.visible)return false;p=p.parent;}return true;}
