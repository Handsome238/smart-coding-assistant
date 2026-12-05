import { createRouter, createWebHashHistory } from 'vue-router'
import WorkspaceView from './views/WorkspaceView.vue'

export const router = createRouter({
  history: createWebHashHistory(),
  routes: [
    { path: '/', redirect: '/custom' },
    { path: '/curated', component: WorkspaceView, props: { sourceType: 'CURATED' } },
    { path: '/custom', component: WorkspaceView, props: { sourceType: 'CUSTOM' } },
    { path: '/free', component: WorkspaceView, props: { sourceType: 'FREE_CODE' } },
    { path: '/:pathMatch(.*)*', redirect: '/custom' },
  ],
})
