import test from 'node:test';
import assert from 'node:assert/strict';
import { fitCrop, moveCrop, resizeCrop, sizeCrop } from '../src/crop-geometry.ts';

test('a new selection stays square and inside the original picture', () => {
  assert.deepEqual(fitCrop({x:950,y:790,size:140},1200,800,200),{x:950,y:600,size:200});
  assert.deepEqual(fitCrop({x:-20,y:-30,size:2000},800,1200,200),{x:0,y:0,size:800});
});
test('moving the selection preserves its size at each image boundary', () => {
  const rect={x:200,y:100,size:300};
  assert.deepEqual(moveCrop(rect,35,50,1200,800),{x:235,y:150,size:300});
  assert.deepEqual(moveCrop(rect,10000,-10000,1200,800),{x:900,y:0,size:300});
  assert.deepEqual(rect,{x:200,y:100,size:300});
});
test('all four resize handles keep the opposite corner fixed', () => {
  const rect={x:200,y:100,size:300};
  assert.deepEqual(resizeCrop(rect,'nw',-50,-50,1000,900,100),{x:150,y:50,size:350});
  assert.deepEqual(resizeCrop(rect,'ne',50,-50,1000,900,100),{x:200,y:50,size:350});
  assert.deepEqual(resizeCrop(rect,'sw',-50,50,1000,900,100),{x:150,y:100,size:350});
  assert.deepEqual(resizeCrop(rect,'se',50,50,1000,900,100),{x:200,y:100,size:350});
});
test('resizing cannot flip the selection or expose empty borders', () => {
  for(const [width,height] of [[200,1600],[1600,200],[500,500]]) {
    const size=Math.min(width,height)*0.75, min=Math.min(width,height)*0.25;
    const rect={x:(width-size)/2,y:(height-size)/2,size};
    for(const corner of ['nw','ne','sw','se']) for(const dx of [-10000,0,10000]) for(const dy of [-10000,0,10000]) {
      const crop=resizeCrop(rect,corner,dx,dy,width,height,min);
      assert.ok(crop.size>=min && crop.x>=0 && crop.y>=0);
      assert.ok(crop.x+crop.size<=width+1e-8 && crop.y+crop.size<=height+1e-8);
    }
  }
});
test('size controls expand around the selected subject', () => {
  assert.deepEqual(sizeCrop({x:200,y:100,size:300},200,1200,800,100),{x:250,y:150,size:200});
  const crop=sizeCrop({x:0,y:0,size:200},800,1200,800,100);
  assert.deepEqual(crop,{x:0,y:0,size:800});
});
test('invalid dimensions are rejected before drawing', () => {
  for(const width of [0,-1,NaN,Infinity]) assert.throws(()=>fitCrop({x:0,y:0,size:10},width,800,10));
  assert.throws(()=>sizeCrop({x:0,y:0,size:100},NaN,800,800,100));
  assert.throws(()=>fitCrop({x:0,y:0,size:100},800,800,0));
});
