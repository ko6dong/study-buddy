<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { reviewsApi } from '../api/endpoints'
import { asApiError, type ApiError } from '../api/client'
import type { AttemptResponse, DueResponse, ReviewItem } from '../api/types'
import { TYPE_LABEL, formatDateTime } from '../lib/format'
import QuestionSolver from '../components/QuestionSolver.vue'
import ErrorBox from '../components/ErrorBox.vue'

const due = ref<DueResponse | null>(null)
const error = ref<ApiError | null>(null)
const solving = ref<number | null>(null)
const results = ref<Record<number, AttemptResponse>>({})

const notes = ref<ReviewItem[]>([])
const noteStatus = ref<'' | 'ACTIVE' | 'MASTERED'>('ACTIVE')

async function loadDue() {
  try {
    due.value = await reviewsApi.due(20)
    results.value = {}
    solving.value = null
  } catch (e) {
    error.value = asApiError(e)
  }
}

async function loadNotes() {
  try {
    notes.value = (await reviewsApi.list(noteStatus.value || undefined)).items
  } catch (e) {
    error.value = asApiError(e)
  }
}

function onGraded(reviewItemId: number, r: AttemptResponse) {
  results.value = { ...results.value, [reviewItemId]: r }
  loadNotes()
}

onMounted(() => {
  loadDue()
  loadNotes()
})
</script>

<template>
  <section>
    <h2>오답 노트 · 복습</h2>
    <ErrorBox :error="error" @close="error = null" />

    <div class="card">
      <div class="panel-head">
        <h3>오늘 복습할 문제 <span v-if="due" class="muted small">({{ due.date }} 기준 {{ due.items.length }}개)</span></h3>
        <button type="button" @click="loadDue">새로고침</button>
      </div>
      <p v-if="due && !due.items.length" class="muted">오늘 복습할 문제가 없습니다.</p>
      <div v-for="item in due?.items ?? []" :key="item.reviewItemId" class="due-item">
        <div class="row space">
          <div>
            <span class="badge">상자 {{ item.box }}</span>
            <span class="badge">{{ TYPE_LABEL[item.question.type] }}</span>
            <span class="small muted"> 예정일 {{ item.dueDate }} · 틀린 횟수 {{ item.wrongCount }}</span>
            <p class="stem-preview">{{ item.question.stem }}</p>
          </div>
          <button
            v-if="solving !== item.reviewItemId && !results[item.reviewItemId]"
            type="button"
            class="primary"
            @click="solving = item.reviewItemId"
          >다시 풀기</button>
          <span v-else-if="results[item.reviewItemId]" class="badge" :class="results[item.reviewItemId]!.correct ? 'ok' : 'bad'">
            {{ results[item.reviewItemId]!.correct ? '맞힘' : '또 틀림' }}
          </span>
        </div>
        <QuestionSolver
          v-if="solving === item.reviewItemId || results[item.reviewItemId]"
          :question="item.question"
          @graded="(r) => onGraded(item.reviewItemId, r)"
        />
      </div>
    </div>

    <div class="card">
      <div class="panel-head">
        <h3>오답 노트</h3>
        <select v-model="noteStatus" @change="loadNotes">
          <option value="ACTIVE">복습 중</option>
          <option value="MASTERED">졸업</option>
          <option value="">전체</option>
        </select>
      </div>
      <p v-if="!notes.length" class="muted">항목이 없습니다.</p>
      <table v-else class="table">
        <thead><tr><th>문제</th><th>유형</th><th>상자</th><th>다음 복습일</th><th>틀린 횟수</th><th>마지막 풀이</th><th>상태</th></tr></thead>
        <tbody>
          <tr v-for="n in notes" :key="n.reviewItemId">
            <td class="stem-cell">{{ n.question.stem }}</td>
            <td>{{ TYPE_LABEL[n.question.type] }}</td>
            <td>{{ n.box }}</td>
            <td>{{ n.dueDate }}</td>
            <td>{{ n.wrongCount }}</td>
            <td class="small">{{ formatDateTime(n.lastAttemptAt) }}</td>
            <td><span class="badge" :class="n.status === 'MASTERED' ? 'ok' : ''">{{ n.status === 'MASTERED' ? '졸업' : '복습 중' }}</span></td>
          </tr>
        </tbody>
      </table>
    </div>
  </section>
</template>
