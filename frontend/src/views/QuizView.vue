<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { quizzesApi } from '../api/endpoints'
import { asApiError, type ApiError } from '../api/client'
import type { AttemptResponse, Difficulty, QuestionType, QuizResponse } from '../api/types'
import { DIFFICULTY_LABEL, DISCARD_LABEL, TYPE_LABEL, formatDateTime } from '../lib/format'
import DocumentPicker from '../components/DocumentPicker.vue'
import QuestionSolver from '../components/QuestionSolver.vue'
import ErrorBox from '../components/ErrorBox.vue'

const TYPES: QuestionType[] = ['MULTIPLE_CHOICE', 'SHORT_ANSWER', 'ESSAY']
const DIFFICULTIES: Difficulty[] = ['EASY', 'NORMAL', 'HARD']

const documentIds = ref<number[]>([])
const types = ref<QuestionType[]>(['MULTIPLE_CHOICE', 'SHORT_ANSWER'])
const difficulty = ref<Difficulty>('NORMAL')
const count = ref(5)
const topic = ref('')
const creating = ref(false)
const error = ref<ApiError | null>(null)

const quiz = ref<QuizResponse | null>(null)
const index = ref(0)
const results = ref<Record<number, AttemptResponse>>({})
const history = ref<QuizResponse[]>([])

const current = computed(() => quiz.value?.questions[index.value] ?? null)
const finished = computed(() => !!quiz.value && index.value >= quiz.value.questions.length)
const total = computed(() => {
  const list = Object.values(results.value)
  return {
    answered: list.length,
    correct: list.filter((r) => r.correct).length,
    score: list.reduce((a, r) => a + r.score, 0),
    max: list.reduce((a, r) => a + r.maxScore, 0),
  }
})

async function loadHistory() {
  try {
    history.value = (await quizzesApi.list(0, 20)).items
  } catch (e) {
    error.value = asApiError(e)
  }
}

function start(q: QuizResponse) {
  quiz.value = q
  index.value = 0
  results.value = {}
}

async function create() {
  creating.value = true
  error.value = null
  try {
    start(
      await quizzesApi.create({
        documentIds: documentIds.value,
        types: types.value,
        difficulty: difficulty.value,
        count: count.value,
        topic: topic.value.trim() || null,
      }),
    )
    await loadHistory()
  } catch (e) {
    error.value = asApiError(e)
  } finally {
    creating.value = false
  }
}

async function remove(q: QuizResponse) {
  if (!confirm(`문제 세트 #${q.id}을 삭제할까요?\n문제·풀이 기록·복습 항목이 함께 지워집니다.`)) return
  try {
    await quizzesApi.remove(q.id)
    if (quiz.value?.id === q.id) quiz.value = null
    await loadHistory()
  } catch (e) {
    error.value = asApiError(e)
  }
}

function onGraded(r: AttemptResponse) {
  results.value = { ...results.value, [r.questionId]: r }
}

onMounted(loadHistory)
</script>

<template>
  <section class="two-col">
    <div>
      <h2>연습문제</h2>
      <form v-if="!quiz" class="card" @submit.prevent="create">
        <DocumentPicker v-model="documentIds" />
        <fieldset>
          <legend>유형</legend>
          <label v-for="t in TYPES" :key="t" class="check">
            <input v-model="types" type="checkbox" :value="t" /> {{ TYPE_LABEL[t] }}
          </label>
        </fieldset>
        <div class="row">
          <label class="field inline">
            난이도
            <select v-model="difficulty">
              <option v-for="d in DIFFICULTIES" :key="d" :value="d">{{ DIFFICULTY_LABEL[d] }}</option>
            </select>
          </label>
          <label class="field inline">
            문제 수 (1~20)
            <input v-model.number="count" type="number" min="1" max="20" />
          </label>
        </div>
        <label class="field">
          주제 (선택)
          <input v-model="topic" type="text" maxlength="200" placeholder="예: 교착상태. 비우면 자료 전체에서 출제" />
        </label>
        <button type="submit" class="primary" :disabled="creating || !documentIds.length || !types.length">
          {{ creating ? '문제를 만들고 검증하는 중…' : '문제 만들기' }}
        </button>
      </form>
      <ErrorBox :error="error" @close="error = null" />

      <article v-if="quiz" class="card">
        <div class="result-meta">
          문제 세트 #{{ quiz.id }} · {{ DIFFICULTY_LABEL[quiz.difficulty] }}
          <span v-if="quiz.topic"> · 주제 “{{ quiz.topic }}”</span> ·
          <span class="badge" :class="quiz.modelMode === 'FAKE' ? 'warn' : 'ok'">{{ quiz.modelMode }}</span>
          <button type="button" class="link" @click="quiz = null">새 문제 만들기</button>
        </div>
        <p class="small">
          요청 {{ quiz.requestedCount }}개 → 통과 {{ quiz.createdCount }}개
          <template v-if="quiz.discardedCount">
            (검증에서 버린 문제 {{ quiz.discardedCount }}개:
            <template v-for="(v, k) in quiz.discardReasons" :key="k">
              <span v-if="v">{{ DISCARD_LABEL[k] ?? k }} {{ v }} </span>
            </template>)
          </template>
        </p>

        <template v-if="current && !finished">
          <QuestionSolver
            :question="current"
            :label="`${index + 1} / ${quiz.questions.length}`"
            @graded="onGraded"
          />
          <div class="row">
            <button type="button" :disabled="index === 0" @click="index--">이전 문제</button>
            <button type="button" class="primary" :disabled="!results[current.id]" @click="index++">
              {{ index + 1 < quiz.questions.length ? '다음 문제' : '결과 보기' }}
            </button>
          </div>
        </template>
        <div v-else-if="finished" class="final">
          <h3>끝!</h3>
          <p>
            {{ total.answered }}문제 중 {{ total.correct }}문제 정답 · 점수 {{ total.score }} / {{ total.max }}
          </p>
          <p class="muted">틀린 문제는 <RouterLink to="/reviews">오답 노트</RouterLink>에 들어갑니다.</p>
          <button type="button" @click="start(quiz)">처음부터 다시 풀기</button>
        </div>
      </article>
    </div>

    <aside class="card history">
      <h3>이전 문제 세트</h3>
      <p v-if="!history.length" class="muted">없음</p>
      <ul>
        <li v-for="h in history" :key="h.id">
          <button type="button" class="link" @click="start(h)">#{{ h.id }} {{ h.createdCount }}문제</button>
          <span class="muted small"> {{ h.topic ?? '전체' }} · {{ formatDateTime(h.createdAt) }}</span>
          <button type="button" class="link danger" @click="remove(h)">삭제</button>
        </li>
      </ul>
    </aside>
  </section>
</template>
