import * as T from 'three';

/** Owns resources for one component instance, including objects removed by batching. */
export class SceneResources {
  private geometries=new Set<T.BufferGeometry>();
  private materials=new Set<T.Material>();
  private textures=new Set<T.Texture>();
  private skeletons=new Set<T.Skeleton>();
  private shadows=new Set<T.LightShadow>();
  private disposed=false;
  track(root:T.Object3D){
    root.traverse(o=>{
      if(o instanceof T.Mesh||o instanceof T.Line||o instanceof T.Points||o instanceof T.Sprite){
        this.geometries.add(o.geometry);
        for(const m of Array.isArray(o.material)?o.material:[o.material]){
          this.materials.add(m);
          for(const v of Object.values(m))if(v instanceof T.Texture)this.textures.add(v);
          if(m instanceof T.ShaderMaterial)for(const u of Object.values(m.uniforms))if(u.value instanceof T.Texture)this.textures.add(u.value);
        }
      }
      if(o instanceof T.SkinnedMesh)this.skeletons.add(o.skeleton);
      if(o instanceof T.DirectionalLight||o instanceof T.PointLight||o instanceof T.SpotLight)this.shadows.add(o.shadow);
    });
  }
  dispose(){
    if(this.disposed)return;this.disposed=true;
    for(const g of this.geometries)g.dispose();
    for(const m of this.materials)m.dispose();
    for(const s of this.skeletons)s.dispose();
    for(const s of this.shadows)s.dispose();
    const closed=new Set<object>();
    for(const t of this.textures){
      const image=t.image as {close?:()=>void}|null;
      if(image&&typeof image.close==='function'&&!closed.has(image)){closed.add(image);image.close();}
      t.dispose();
    }
    this.geometries.clear();this.materials.clear();this.textures.clear();this.skeletons.clear();this.shadows.clear();
  }
}
let nextId=0;
const active=new Set<number>();
export function registerRenderer(){const id=++nextId;active.add(id);return {id,release:()=>active.delete(id)};}
export function rendererDiagnostics(){return {created:nextId,activeRenderers:active.size};}
