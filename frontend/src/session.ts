import { defineStore } from 'pinia';
export const useSessionStore = defineStore('session', {
  state: () => ({ token: sessionStorage.getItem('neichang-java-token') || '' }),
  actions: {
    setToken(token: string) { this.token = token; sessionStorage.setItem('neichang-java-token', token); },
    clear() { this.token = ''; sessionStorage.removeItem('neichang-java-token'); }
  }
});
