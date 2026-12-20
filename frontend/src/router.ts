import { createRouter, createWebHistory } from 'vue-router'
import DocumentsView from './views/DocumentsView.vue'

export const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', redirect: '/documents' },
    { path: '/documents', component: DocumentsView, meta: { title: '자료' } },
    { path: '/summaries', component: () => import('./views/SummaryView.vue'), meta: { title: '요약본' } },
    { path: '/cheatsheets', component: () => import('./views/CheatsheetView.vue'), meta: { title: '족보' } },
    { path: '/quizzes', component: () => import('./views/QuizView.vue'), meta: { title: '연습문제' } },
    { path: '/reviews', component: () => import('./views/ReviewView.vue'), meta: { title: '오답 노트' } },
    { path: '/templates', component: () => import('./views/TemplatesView.vue'), meta: { title: '양식' } },
    { path: '/:pathMatch(.*)*', redirect: '/documents' },
  ],
})

router.afterEach((to) => {
  document.title = to.meta.title ? `${String(to.meta.title)} · study-buddy` : 'study-buddy'
})
