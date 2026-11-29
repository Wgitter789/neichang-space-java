import { createApp } from 'vue';
import AvatarCropper from './components/AvatarCropper.vue';
export function mountAvatarCropper(host: HTMLElement, file: File, callbacks: { onApply: (image: string) => void; onCancel: () => void; onError: (message: string) => void }) {
  const app = createApp(AvatarCropper, { file, ...callbacks });
  app.mount(host);
  return () => app.unmount();
}
