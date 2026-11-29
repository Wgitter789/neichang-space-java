export interface CropRect { x: number; y: number; size: number }
export type CropCorner = 'nw' | 'ne' | 'sw' | 'se';
export const clamp = (value: number, min: number, max: number) => Math.min(max, Math.max(min, value));
function dimensions(width: number, height: number, ...values: number[]) {
  if (![width, height, ...values].every(Number.isFinite) || width <= 0 || height <= 0) throw new Error('Invalid crop dimensions');
}
/** Original-image pixels. The selected square always stays inside the image. */
export function fitCrop(rect: CropRect, width: number, height: number, minSize: number): CropRect {
  dimensions(width, height, rect.x, rect.y, rect.size, minSize);
  if (minSize <= 0) throw new Error('Invalid minimum crop size');
  const size = clamp(rect.size, Math.min(minSize, width, height), Math.min(width, height));
  return { x: clamp(rect.x, 0, width - size), y: clamp(rect.y, 0, height - size), size };
}
export function moveCrop(rect: CropRect, dx: number, dy: number, width: number, height: number): CropRect {
  return fitCrop({ ...rect, x: rect.x + dx, y: rect.y + dy }, width, height, rect.size);
}
/** Keep the opposite corner fixed while a handle follows the pointer. */
export function resizeCrop(rect: CropRect, corner: CropCorner, dx: number, dy: number, width: number, height: number, minSize: number): CropRect {
  dimensions(width, height, rect.x, rect.y, rect.size, dx, dy, minSize);
  const east = corner.includes('e'), south = corner.includes('s');
  const anchorX = rect.x + (east ? 0 : rect.size), anchorY = rect.y + (south ? 0 : rect.size);
  const maximum = Math.min(east ? width - anchorX : anchorX, south ? height - anchorY : anchorY);
  const change = ((east ? dx : -dx) + (south ? dy : -dy)) / 2;
  const size = clamp(rect.size + change, Math.min(minSize, maximum), maximum);
  return { x: east ? anchorX : anchorX - size, y: south ? anchorY : anchorY - size, size };
}
export function sizeCrop(rect: CropRect, size: number, width: number, height: number, minSize: number): CropRect {
  return fitCrop({ x: rect.x + (rect.size - size) / 2, y: rect.y + (rect.size - size) / 2, size }, width, height, minSize);
}
