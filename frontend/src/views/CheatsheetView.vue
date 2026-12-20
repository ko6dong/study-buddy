<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { cheatsheetsApi } from '../api/endpoints'
import { asApiError, type ApiError } from '../api/client'
import type { Category, CheatsheetResponse, Citation } from '../api/types'
import { formatDateTime } from '../lib/format'
import { uniqueCitations } from '../lib/markdown'
import DocumentPicker from '../components/DocumentPicker.vue'
import TemplateSelect from '../components/TemplateSelect.vue'
import MarkdownView from '../components/MarkdownView.vue'
import ErrorBox from '../components/ErrorBox.vue'

const CATEGORIES = [
  { key: 'definitions', label: '핵심 용어' },
  { key: 'formulas', label: '공식' },
  { key: 'comparisons', label: '비교표' },
  { key: 'pitfalls', label: '헷갈리는 점' },
  { key: 'expectedQuestions', label: '예상 문제' },
] as const

const documentIds = ref<number[]>([])
const templateId = ref<number | null>(null)
const creating = ref(false)
const error = ref<ApiError | null>(null)
const result = ref<CheatsheetResponse | null>(null)
const history = ref<CheatsheetResponse[]>([])

function category(r: CheatsheetResponse, key: (typeof CATEGORIES)[number]['key']): Category<{ citations: Citation[] }> {
  return r[key] as Category<{ citations: Citation[] }>
}

const citations = computed(() => {
  const r = result.value
  if (!r) return []
  return uniqueCitations(CATEGORIES.flatMap((c) => category(r, c.key)?.items.flatMap((i) => i.citations) ?? []))
})

async function loadHistory() {
  try {
    history.value = (await cheatsheetsApi.list(0, 20)).items
  } catch (e) {
    error.value = asApiError(e)
  }
}

async function create() {
  creating.value = true
  error.value = null
  try {
    result.value = await cheatsheetsApi.create(documentIds.value, templateId.value)
    await loadHistory()
  } catch (e) {
    error.value = asApiError(e)
  } finally {
    creating.value = false
  }
}

async function remove(s: CheatsheetResponse) {
  if (!confirm(`족보 #${s.id}을 삭제할까요?`)) return
  try {
    await cheatsheetsApi.remove(s.id)
    if (result.value?.id === s.id) result.value = null
    await loadHistory()
  } catch (e) {
    error.value = asApiError(e)
  }
}

onMounted(loadHistory)
</script>

<template>
  <section class="two-col">
    <div>
      <h2>족보</h2>
      <form class="card" @submit.prevent="create">
        <DocumentPicker v-model="documentIds" />
        <TemplateSelect v-model="templateId" kind="CHEATSHEET" />
        <button type="submit" class="primary" :disabled="creating || !documentIds.length">
          {{ creating ? '만드는 중… (모델 호출에 시간이 걸릴 수 있어요)' : '족보 만들기' }}
        </button>
      </form>
      <ErrorBox :error="error" @close="error = null" />

      <article v-if="result" class="card result">
        <div class="result-meta">
          족보 #{{ result.id }} ·
          <span class="badge" :class="result.modelMode === 'FAKE' ? 'warn' : 'ok'">{{ result.modelMode }}</span>
          <span v-if="result.droppedCount"> · 근거가 맞지 않아 뺀 항목 {{ result.droppedCount }}개</span>
          · {{ formatDateTime(result.createdAt) }}
        </div>
        <ul class="chips">
          <li v-for="c in CATEGORIES" :key="c.key" :class="{ empty: category(result, c.key)?.notFoundInSource }">
            {{ c.label }}
            <strong v-if="!category(result, c.key)?.notFoundInSource">{{ category(result, c.key)?.items.length ?? 0 }}</strong>
            <span v-else>자료에 없음</span>
          </li>
        </ul>
        <MarkdownView :markdown="result.markdown" :citations="citations" />
      </article>
    </div>

    <aside class="card history">
      <h3>이전 족보</h3>
      <p v-if="!history.length" class="muted">없음</p>
      <ul>
        <li v-for="h in history" :key="h.id">
          <button type="button" class="link" @click="result = h">#{{ h.id }}</button>
          <span class="muted small"> 자료 {{ h.documentIds.join(', ') }} · {{ formatDateTime(h.createdAt) }}</span>
          <button type="button" class="link danger" @click="remove(h)">삭제</button>
        </li>
      </ul>
    </aside>
  </section>
</template>
