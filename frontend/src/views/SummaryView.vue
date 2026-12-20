<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { summariesApi } from '../api/endpoints'
import { asApiError, type ApiError } from '../api/client'
import type { SummaryMode, SummaryResponse } from '../api/types'
import { formatDateTime } from '../lib/format'
import { uniqueCitations } from '../lib/markdown'
import DocumentPicker from '../components/DocumentPicker.vue'
import TemplateSelect from '../components/TemplateSelect.vue'
import MarkdownView from '../components/MarkdownView.vue'
import ErrorBox from '../components/ErrorBox.vue'

const documentIds = ref<number[]>([])
const mode = ref<SummaryMode>('ONE_PAGE')
const templateId = ref<number | null>(null)
const creating = ref(false)
const error = ref<ApiError | null>(null)
const result = ref<SummaryResponse | null>(null)
const history = ref<SummaryResponse[]>([])

const citations = computed(() =>
  uniqueCitations(result.value?.sections.flatMap((s) => s.statements.flatMap((st) => st.citations)) ?? []),
)

async function loadHistory() {
  try {
    history.value = (await summariesApi.list(0, 20)).items
  } catch (e) {
    error.value = asApiError(e)
  }
}

async function create() {
  creating.value = true
  error.value = null
  try {
    result.value = await summariesApi.create(documentIds.value, mode.value, templateId.value)
    await loadHistory()
  } catch (e) {
    error.value = asApiError(e)
  } finally {
    creating.value = false
  }
}

async function remove(s: SummaryResponse) {
  if (!confirm(`요약본 #${s.id}을 삭제할까요?`)) return
  try {
    await summariesApi.remove(s.id)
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
      <h2>요약본</h2>
      <form class="card" @submit.prevent="create">
        <DocumentPicker v-model="documentIds" />
        <fieldset>
          <legend>분량</legend>
          <label class="check"><input v-model="mode" type="radio" value="ONE_PAGE" /> 한 장 요약</label>
          <label class="check"><input v-model="mode" type="radio" value="DETAILED" /> 상세 요약</label>
        </fieldset>
        <TemplateSelect v-model="templateId" kind="SUMMARY" />
        <button type="submit" class="primary" :disabled="creating || !documentIds.length">
          {{ creating ? '만드는 중… (모델 호출에 시간이 걸릴 수 있어요)' : '요약본 만들기' }}
        </button>
      </form>
      <ErrorBox :error="error" @close="error = null" />

      <article v-if="result" class="card result">
        <div class="result-meta">
          요약본 #{{ result.id }} · {{ result.mode === 'ONE_PAGE' ? '한 장' : '상세' }} ·
          <span class="badge" :class="result.modelMode === 'FAKE' ? 'warn' : 'ok'">{{ result.modelMode }}</span>
          <span v-if="result.droppedCount"> · 근거가 맞지 않아 뺀 문장 {{ result.droppedCount }}개</span>
          · {{ formatDateTime(result.createdAt) }}
        </div>
        <MarkdownView :markdown="result.markdown" :citations="citations" />
      </article>
    </div>

    <aside class="card history">
      <h3>이전 요약본</h3>
      <p v-if="!history.length" class="muted">없음</p>
      <ul>
        <li v-for="h in history" :key="h.id">
          <button type="button" class="link" @click="result = h">#{{ h.id }} {{ h.mode === 'ONE_PAGE' ? '한 장' : '상세' }}</button>
          <span class="muted small"> 자료 {{ h.documentIds.join(', ') }} · {{ formatDateTime(h.createdAt) }}</span>
          <button type="button" class="link danger" @click="remove(h)">삭제</button>
        </li>
      </ul>
    </aside>
  </section>
</template>
