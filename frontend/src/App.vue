<script setup lang="ts">
import { onMounted } from 'vue'
import { loadSystemStatus, systemError, systemStatus } from './lib/store'
import CitationDialog from './components/CitationDialog.vue'

const NAV = [
  { to: '/documents', label: '자료' },
  { to: '/summaries', label: '요약본' },
  { to: '/cheatsheets', label: '족보' },
  { to: '/quizzes', label: '연습문제' },
  { to: '/reviews', label: '오답 노트' },
  { to: '/templates', label: '양식' },
]

onMounted(loadSystemStatus)
</script>

<template>
  <header class="app-header">
    <div class="brand">study-buddy</div>
    <nav>
      <RouterLink v-for="n in NAV" :key="n.to" :to="n.to">{{ n.label }}</RouterLink>
    </nav>
    <div class="status" aria-live="polite">
      <template v-if="systemStatus">
        <span
          class="badge"
          :class="systemStatus.modelMode === 'FAKE' ? 'warn' : 'ok'"
          :title="systemStatus.modelMode === 'FAKE' ? 'API 키 없이 규칙으로 결과를 만듭니다' : 'Claude 로 결과를 만듭니다'"
        >{{ systemStatus.modelMode }} 모드</span>
        <span v-if="systemStatus.chatModel" class="small">{{ systemStatus.chatModel }}</span>
        <span class="small muted" title="임베딩 모델">임베딩 {{ systemStatus.embeddingModel }} ({{ systemStatus.embeddingDimensions }}차원)</span>
      </template>
      <template v-else-if="systemError">
        <span class="badge bad" :title="systemError.detail">서버 연결 안 됨</span>
        <button type="button" class="link" @click="loadSystemStatus">다시 확인</button>
      </template>
      <span v-else class="muted small">상태 확인 중…</span>
    </div>
  </header>
  <main class="container">
    <RouterView />
  </main>
  <CitationDialog />
</template>
