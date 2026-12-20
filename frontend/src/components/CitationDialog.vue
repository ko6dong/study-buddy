<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { documentsApi } from '../api/endpoints'
import { asApiError, type ApiError } from '../api/client'
import type { ChunkResponse } from '../api/types'
import { closeCitation, openedCitation } from '../lib/store'
import { citationLocation } from '../lib/format'
import ErrorBox from './ErrorBox.vue'

const chunk = ref<ChunkResponse | null>(null)
const error = ref<ApiError | null>(null)
const loading = ref(false)

const citation = computed(() => openedCitation.value?.citation ?? null)

watch(citation, async (c) => {
  chunk.value = null
  error.value = null
  if (!c) return
  loading.value = true
  try {
    chunk.value = await documentsApi.chunk(c.chunkId)
  } catch (e) {
    error.value = asApiError(e)
  } finally {
    loading.value = false
  }
})

/** 청크 원문을 인용문 앞·인용문·뒤로 나눈다 (텍스트로만 그린다). */
const parts = computed(() => {
  const content = chunk.value?.content ?? ''
  const quote = citation.value?.quote ?? ''
  const i = quote ? content.indexOf(quote) : -1
  if (i < 0) return { before: content, hit: '', after: '' }
  return { before: content.slice(0, i), hit: quote, after: content.slice(i + quote.length) }
})
</script>

<template>
  <div v-if="openedCitation" class="modal-backdrop" @click.self="closeCitation">
    <div class="modal" role="dialog" aria-modal="true" aria-label="근거 보기">
      <div class="modal-head">
        <h3>근거 {{ openedCitation.label }}</h3>
        <button type="button" class="link" @click="closeCitation">닫기</button>
      </div>
      <template v-if="citation">
        <p class="muted">
          {{ citation.documentTitle }}
          <span v-if="citationLocation(citation)"> · {{ citationLocation(citation) }}</span>
          · 청크 #{{ citation.chunkId }}
        </p>
        <blockquote class="quote">“{{ citation.quote }}”</blockquote>
        <h4>청크 원문</h4>
        <p v-if="loading" class="muted">불러오는 중…</p>
        <template v-else-if="error">
          <p v-if="error.code === 'CHUNK_NOT_FOUND'" class="muted">
            원본 자료가 삭제되어 청크를 불러올 수 없습니다. 위 인용문은 생성 당시 저장된 사본입니다.
          </p>
          <ErrorBox v-else :error="error" @close="error = null" />
        </template>
        <pre v-else-if="chunk" class="chunk-content">{{ parts.before }}<mark v-if="parts.hit">{{ parts.hit }}</mark>{{ parts.after }}</pre>
      </template>
      <p v-else class="muted">이 각주와 짝지은 근거를 찾지 못했습니다.</p>
    </div>
  </div>
</template>
