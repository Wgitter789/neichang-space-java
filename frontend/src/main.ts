import { createApp, h } from 'vue';
import { createPinia } from 'pinia';
import { createRouter, createWebHashHistory, RouterView } from 'vue-router';
import App from './App.vue';
import './compat/style.css';
import './compat/theme.css';
import './compat/features.css';
const router = createRouter({ history: createWebHashHistory(), routes: [{ path: '/:pathMatch(.*)*', component: App }] });
createApp({ render: () => h(RouterView) }).use(createPinia()).use(router).mount('#app');
