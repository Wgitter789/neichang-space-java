import test from 'node:test';
import assert from 'node:assert/strict';
import {localTimeOfDay,coarseCoordinates,createDeviceEnvironment} from '../src/island/deviceEnvironment.ts';
test('device local time selects day, sunset and night without using the server timezone',()=>{
  assert.equal(localTimeOfDay(new Date(2026,11,3,12)),'day');assert.equal(localTimeOfDay(new Date(2026,11,3,18)),'sunset');assert.equal(localTimeOfDay(new Date(2026,11,3,23)),'night');assert.equal(localTimeOfDay(new Date(2026,11,3,4)),'night');
});
test('precise device coordinates are reduced before a weather request',()=>assert.deepEqual(coarseCoordinates(23.123456,113.123456),{latitude:23.1,longitude:113.1}));
test('late weather replies cannot override a manual choice or an unmounted scene',async()=>{
  const descriptor=Object.getOwnPropertyDescriptor(globalThis,'navigator');let resolveQuery;
  Object.defineProperty(globalThis,'navigator',{configurable:true,value:{geolocation:{getCurrentPosition(ok){ok({coords:{latitude:23.12345,longitude:113.12345}});}}}});
  try{
    const state={weather:'sunny',timeOfDay:'day'};let received;
    const env=createDeviceEnvironment(state,coords=>{received=coords;return new Promise(r=>resolveQuery=r);});const done=env.sync();await Promise.resolve();env.manualWeather();state.weather='afterRain';resolveQuery({weather:'cloudy'});await done;assert.equal(state.weather,'afterRain');assert.deepEqual(received,{latitude:23.1,longitude:113.1});
    const pending=env.sync();await Promise.resolve();env.dispose();resolveQuery({weather:'lightRain'});await pending;assert.equal(state.weather,'afterRain');
  }finally{if(descriptor)Object.defineProperty(globalThis,'navigator',descriptor);else delete globalThis.navigator;}
});
