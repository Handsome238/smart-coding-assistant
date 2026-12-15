import { createRouter, createWebHashHistory } from 'vue-router'
import WorkspaceView from './views/WorkspaceView.vue'

export const router = createRouter({
  history: createWebHashHistory(),
  routes: [
    { path: '/', component: () => import('./views/HomeView.vue') },
    { path: '/curated', component: () => import('./views/CuratedView.vue') },
    { path: '/custom', component: WorkspaceView, props: { sourceType: 'CUSTOM' } },
    { path: '/custom/:id', component: () => import('./views/ExerciseView.vue'), props: true },
    { path: '/learning', component: () => import('./views/LearningView.vue') },
    { path: '/free', component: WorkspaceView, props: { sourceType: 'FREE_CODE' } },
    { path: '/:pathMatch(.*)*', redirect: '/custom' },
  ],
})
