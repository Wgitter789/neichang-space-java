<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import { clamp, fitCrop, moveCrop, resizeCrop, sizeCrop, type CropCorner, type CropRect } from '../crop-geometry';
const props = defineProps<{ file: File }>();
const emit = defineEmits<{ apply: [image: string]; cancel: []; error: [message: string] }>();
const stage = ref<HTMLDivElement>(), canvas = ref<HTMLCanvasElement>(), preview = ref<HTMLCanvasElement>();
const ready = ref(false), selection = ref<CropRect>({x:0,y:0,size:1});
const dimension = 360, padding = 18;
const corners: {id: CropCorner; label: string}[] = [
  {id:'nw',label:'调整裁剪框左上角'}, {id:'ne',label:'调整裁剪框右上角'},
  {id:'sw',label:'调整裁剪框左下角'}, {id:'se',label:'调整裁剪框右下角'}
];
let image: ImageBitmap | undefined, disposed = false;
let gesture: {pointer: number; kind: 'move'|'draw'|CropCorner; start: {x:number;y:number}; rect: CropRect} | undefined;
const pointers = new Map<number,{x:number;y:number}>();
let pinch: {distance:number;center:{x:number;y:number};rect:CropRect} | undefined;
let view = { scale: 1, x: 0, y: 0 };
const minimum = () => Math.min(image!.width, image!.height) * 0.25;
const maximum = () => Math.min(image!.width, image!.height);
const ratio = computed(() => ready.value && image ? selection.value.size / maximum() : 0.75);
const selectionStyle = computed(() => ({
  left: (view.x + selection.value.x * view.scale) / dimension * 100 + '%',
  top: (view.y + selection.value.y * view.scale) / dimension * 100 + '%',
  width: selection.value.size * view.scale / dimension * 100 + '%',
  height: selection.value.size * view.scale / dimension * 100 + '%'
}));
const cropText = computed(() => `${Math.round(selection.value.size)} × ${Math.round(selection.value.size)} 像素`);
function draw() {
  if (!image || !canvas.value || !preview.value) return;
  const ctx = canvas.value.getContext('2d')!, rect = selection.value;
  ctx.fillStyle = '#e8ede9'; ctx.fillRect(0,0,dimension,dimension);
  ctx.drawImage(image, view.x, view.y, image.width * view.scale, image.height * view.scale);
  ctx.fillStyle = '#12251f99'; ctx.fillRect(0,0,dimension,dimension);
  ctx.save(); ctx.beginPath();
  ctx.rect(view.x + rect.x * view.scale, view.y + rect.y * view.scale, rect.size * view.scale, rect.size * view.scale);
  ctx.clip(); ctx.drawImage(image, view.x, view.y, image.width * view.scale, image.height * view.scale); ctx.restore();
  const small = preview.value.getContext('2d')!;
  small.fillStyle = '#fff'; small.fillRect(0,0,128,128);
  small.drawImage(image,rect.x,rect.y,rect.size,rect.size,0,0,128,128);
}
function update(rect: CropRect) { selection.value = fitCrop(rect,image!.width,image!.height,minimum()); draw(); }
function setSize(value: number) {
  if (!image) return;
  update(sizeCrop(selection.value, maximum() * clamp(value,0.25,1), image.width,image.height,minimum()));
}
function point(event: PointerEvent) {
  const bounds = stage.value!.getBoundingClientRect();
  return {x: ((event.clientX - bounds.left) * dimension / bounds.width - view.x) / view.scale,
    y: ((event.clientY - bounds.top) * dimension / bounds.height - view.y) / view.scale};
}
function down(event: PointerEvent) {
  if (!ready.value || (event.pointerType === 'mouse' && event.button !== 0)) return;
  const position = point(event), handle = (event.target as HTMLElement).closest<HTMLElement>('[data-corner]');
  if (!handle && (position.x < 0 || position.x > image!.width || position.y < 0 || position.y > image!.height)) return;
  if (gesture) {
    if (event.pointerType !== 'touch' || pointers.size >= 2) return;
    event.preventDefault(); pointers.set(event.pointerId,position); stage.value!.setPointerCapture(event.pointerId);
    const [a,b] = [...pointers.values()];
    if (a && b) pinch={distance:Math.hypot(b.x-a.x,b.y-a.y),center:{x:(a.x+b.x)/2,y:(a.y+b.y)/2},rect:{...selection.value}};
    return;
  }
  const rect = selection.value;
  const inside = position.x >= rect.x && position.x <= rect.x + rect.size && position.y >= rect.y && position.y <= rect.y + rect.size;
  event.preventDefault(); (handle || stage.value!).focus({preventScroll:true});
  gesture = {pointer:event.pointerId,kind:handle ? handle.dataset.corner as CropCorner : inside ? 'move' : 'draw',start:position,rect:{...rect}};
  pointers.set(event.pointerId,position);
  stage.value!.setPointerCapture(event.pointerId);
}
function move(event: PointerEvent) {
  if (!image || !pointers.has(event.pointerId)) return;
  pointers.set(event.pointerId,point(event));
  if (pinch && pointers.size === 2) {
    const [a,b] = [...pointers.values()];
    if (a && b && pinch.distance > 0) {
      const rect=sizeCrop(pinch.rect,pinch.rect.size*Math.hypot(b.x-a.x,b.y-a.y)/pinch.distance,image.width,image.height,minimum());
      update(moveCrop(rect,(a.x+b.x)/2-pinch.center.x,(a.y+b.y)/2-pinch.center.y,image.width,image.height));
    }
    return;
  }
  if (!gesture || gesture.pointer !== event.pointerId) return;
  const next = point(event), dx = next.x - gesture.start.x, dy = next.y - gesture.start.y;
  if (gesture.kind === 'move') update(moveCrop(gesture.rect,dx,dy,image.width,image.height));
  else if (gesture.kind === 'draw') {
    const size = Math.max(Math.abs(dx),Math.abs(dy),minimum());
    update({x:dx>=0?gesture.start.x:gesture.start.x-size,y:dy>=0?gesture.start.y:gesture.start.y-size,size});
  } else update(resizeCrop(gesture.rect,gesture.kind,dx,dy,image.width,image.height,minimum()));
}
function up(event: PointerEvent) {
  if (!pointers.delete(event.pointerId)) return;
  pinch=undefined;
  const remaining=[...pointers.entries()][0];
  gesture=remaining ? {pointer:remaining[0],kind:'move',start:remaining[1],rect:{...selection.value}} : undefined;
}
function key(event: KeyboardEvent) {
  if (!image) return;
  const step = (event.shiftKey ? 20 : 5) / view.scale;
  const shifts: Record<string,[number,number]> = {ArrowLeft:[-step,0],ArrowRight:[step,0],ArrowUp:[0,-step],ArrowDown:[0,step]};
  if (shifts[event.key]) {
    event.preventDefault();
    const [dx,dy] = shifts[event.key]!, handle = (event.target as HTMLElement).dataset.corner as CropCorner | undefined;
    update(handle ? resizeCrop(selection.value,handle,dx,dy,image.width,image.height,minimum()) : moveCrop(selection.value,dx,dy,image.width,image.height));
  } else if (['+','=','-','_'].includes(event.key)) {
    event.preventDefault(); setSize(ratio.value + (['+','='].includes(event.key)?0.05:-0.05));
  }
}
function reset() {
  if (!image) return;
  const size = maximum() * 0.75;
  update({x:(image.width-size)/2,y:(image.height-size)/2,size});
}
function apply() {
  if (!ready.value || !image) return;
  const output = document.createElement('canvas'); output.width = output.height = 256;
  const ctx = output.getContext('2d')!, rect = selection.value;
  ctx.fillStyle = '#fff'; ctx.fillRect(0,0,256,256); ctx.imageSmoothingQuality = 'high';
  ctx.drawImage(image,rect.x,rect.y,rect.size,rect.size,0,0,256,256);
  emit('apply',output.toDataURL('image/jpeg',0.86));
}
onMounted(async () => {
  try {
    const bitmap = await createImageBitmap(props.file);
    if (disposed) { bitmap.close(); return; }
    if (bitmap.width * bitmap.height > 40_000_000) { bitmap.close(); throw new Error('请选择不超过 4000 万像素的图片'); }
    image = bitmap;
    const scale = (dimension-padding*2) / Math.max(bitmap.width,bitmap.height);
    view = {scale,x:(dimension-bitmap.width*scale)/2,y:(dimension-bitmap.height*scale)/2};
    ready.value = true; reset(); stage.value?.focus();
  } catch (error) { if (!disposed) emit('error',error instanceof Error ? error.message : '无法读取图片'); }
});
onBeforeUnmount(() => { disposed = true; gesture = undefined; pinch=undefined; pointers.clear(); image?.close(); });
</script>

<template>
  <section class="avatar-cropper" aria-label="自定义裁剪头像">
    <div class="crop-heading"><strong>自定义裁剪</strong><span>{{ file.name }} · {{ Math.ceil(file.size / 1024) }} KB</span></div>
    <p id="crop-help">拖动框内移动选区，拖动四角调整大小；也可在图片上拖出新选区。保持方形。</p>
    <div class="crop-layout">
      <div ref="stage" class="crop-stage custom-crop-stage" tabindex="0" aria-label="自定义头像裁剪区" aria-describedby="crop-help" @pointerdown="down" @pointermove="move" @pointerup="up" @pointercancel="up" @lostpointercapture="up" @keydown="key" @wheel.prevent="setSize(ratio*Math.exp(-clamp($event.deltaY,-100,100)*0.002))">
        <canvas ref="canvas" :width="dimension" :height="dimension" aria-label="完整原图和裁剪选区"></canvas>
        <div v-if="ready" class="crop-selection" :style="selectionStyle">
          <span class="crop-grid" aria-hidden="true"></span>
          <button v-for="corner in corners" :key="corner.id" type="button" class="crop-handle" :data-corner="corner.id" :aria-label="corner.label" title="拖动调整选区；方向键微调"></button>
        </div>
      </div>
      <div class="crop-preview"><canvas ref="preview" width="128" height="128" aria-label="方形头像预览"></canvas><span>裁剪结果预览</span></div>
    </div>
    <p v-if="!ready" role="status">正在读取图片…</p>
    <p v-else class="crop-size" aria-live="polite">已选区域：{{ cropText }} · 导出 256 × 256</p>
    <div class="crop-zoom"><button type="button" class="secondary" aria-label="缩小选区" :disabled="!ready || ratio <= 0.25" @click="setSize(ratio-0.05)">−</button><label><span class="visually-hidden">裁剪选区大小</span><input type="range" min="0.25" max="1" step="0.01" :value="ratio" :disabled="!ready" :aria-valuetext="Math.round(ratio*100)+'%'" @input="setSize(Number(($event.target as HTMLInputElement).value))"></label><button type="button" class="secondary" aria-label="放大选区" :disabled="!ready || ratio >= 1" @click="setSize(ratio+0.05)">＋</button><output>{{ Math.round(ratio*100) }}%</output></div>
    <div class="crop-actions"><button type="button" class="quiet" :disabled="!ready" @click="reset">重置裁剪</button><button type="button" class="secondary" @click="emit('cancel')">取消裁剪</button><button type="button" class="primary" :disabled="!ready" @click="apply">使用此裁剪</button></div>
  </section>
</template>
