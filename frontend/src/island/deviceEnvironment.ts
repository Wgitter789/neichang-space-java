import {reactive} from 'vue';
import type {TimeOfDay,WeatherState} from './types';
export function localTimeOfDay(date=new Date()):TimeOfDay {const h=date.getHours();return h>=5&&h<17?'day':h>=17&&h<19?'sunset':'night';}
export function coarseCoordinates(latitude:number,longitude:number){return {latitude:Math.round(latitude*10)/10,longitude:Math.round(longitude*10)/10};}
export function createDeviceEnvironment(state:{weather:WeatherState;timeOfDay:TimeOfDay},query:(coords:{latitude:number;longitude:number},signal:AbortSignal)=>Promise<{weather:WeatherState}>){
  let disposed=false,manual=0,request=0,abort:AbortController|undefined;
  const status=reactive({text:'尚未获取本地天气',loading:false});
  state.timeOfDay=localTimeOfDay();
  const manualWeather=()=>{manual++;};
  async function sync(){
    if(disposed||status.loading)return;const own=++request,revision=manual;abort?.abort();abort=new AbortController();status.loading=true;
    if(!navigator.geolocation){status.text='设备不支持定位，可手动选择天气';status.loading=false;return;}
    status.text='等待设备定位授权';
    try{
      const coords=await new Promise<GeolocationCoordinates>((resolve,reject)=>navigator.geolocation.getCurrentPosition(p=>resolve(p.coords),reject,{enableHighAccuracy:false,timeout:10000,maximumAge:900000}));
      if(disposed||own!==request)return;status.text='正在获取本地天气';
      const result=await query(coarseCoordinates(coords.latitude,coords.longitude),abort.signal);
      if(disposed||own!==request)return;if(manual===revision)state.weather=result.weather;
      status.text=manual===revision?'本地天气已同步':'已保留手动天气';
    }catch(e){if(disposed||own!==request)return;status.text=typeof e==='object'&&e!==null&&'code' in e&&e.code===1?'未授权定位，可手动选择天气':'天气暂不可用，可手动选择';}
    finally{if(own===request)status.loading=false;}
  }
  return {status,sync,manualWeather,dispose(){disposed=true;request++;abort?.abort();}};
}
