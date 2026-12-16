import type {EnvironmentConfig} from './environmentConfig';
import type {ModelProgress} from './modelTransfer';
export type {WeatherState,TimeOfDay,EnvironmentConfig} from './environmentConfig';
export interface IslandSceneProps {
  level?:number;
  unlockedElements?:string[];
  weather?:EnvironmentConfig['weather'];
  timeOfDay?:EnvironmentConfig['timeOfDay'];
  autoRotate?:boolean;
  interactive?:boolean;
  paused?:boolean;
  roaming?:boolean;
  smoke?:boolean;
  waterFlow?:boolean;
  modelUrl?:string;
  fallbackUrl?:string;
  renderMode?:'auto'|'fallback';
}
export interface IslandSceneOptions {
  modelUrl:string;
  signal:AbortSignal;
  onProgress:ModelProgress;
  onContextLost:()=>void;
}
