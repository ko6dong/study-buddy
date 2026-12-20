<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { documentsApi } from '../api/endpoints'
import { ApiError, asApiError } from '../api/client'
import type { ChunkResponse, DocumentResponse, Page } from '../api/types'
import { FAILURE_LABEL, STATUS_LABEL, formatBytes, formatDateTime } from '../lib/format'
import { systemStatus } from '../lib/store'
import ErrorBox from '../components/ErrorBox.vue'

const ALLOWED_EXT = ['pdf', 'md', 'markdown', 'txt']
const PAGE_SIZE = 20
const POLL_MS = 1500

const docs = ref<Page<DocumentResponse> | null>(null)
const page = ref(0)
const error = ref<ApiError | null>(null)
const uploadError = ref<ApiError | null>(null)
const uploading = ref(false)
const dragOver = ref(false)
const title = ref('')
const fileInput = ref<HTMLInputElement | null>(null)
const notice = ref('')

const maxBytes = computed(() => systemStatus.value?.maxUploadBytes ?? 20971520)
const timers = new Map<number, number>()

async function load() {
  try {
    docs.value = await documentsApi.list(page.value, PAGE_SIZE)
    error.value = null
    for (const d of docs.value.items) if (!isDone(d)) poll(d.id)
  } catch (e) {
    error.value = asApiError(e)
  }
}

function isDone(d: DocumentResponse) {
  return d.status === 'READY' || d.status === 'FAILED'
}

function replace(d: DocumentResponse) {
  if (!docs.value) return
  const i = docs.value.items.findIndex((x) => x.id === d.id)
  if (i >= 0) docs.value.items[i] = d
}

/** 처리 상태를 READY/FAILED 가 될 때까지 확인한다. */
function poll(id: number) {
  if (timers.has(id)) return
  const tick = async () => {
    try {
      const d = await documentsApi.get(id)
      replace(d)
      if (isDone(d)) {
        timers.delete(id)
        if (d.status === 'READY') notice.value = `“${d.title}” 준비 완료 (청크 ${d.chunkCount}개)`
        return
      }
    } catch (e) {
      const err = asApiError(e)
      if (err.code === 'DOCUMENT_NOT_FOUND') {
        timers.delete(id)
        return
      }
    }
    timers.set(id, window.setTimeout(tick, POLL_MS))
  }
  timers.set(id, window.setTimeout(tick, POLL_MS))
}

function clientCheck(file: File): ApiError | null {
  const dot = file.name.lastIndexOf('.')
  const ext = dot > 0 ? file.name.slice(dot + 1).toLowerCase() : ''
  if (!ALLOWED_EXT.includes(ext)) {
    return new ApiError(0, 'UNSUPPORTED_FILE_TYPE', `지원하지 않는 형식입니다: ${file.name} (PDF·Markdown·TXT만 가능)`)
  }
  if (file.size === 0) return new ApiError(0, 'EMPTY_FILE', '빈 파일은 올릴 수 없습니다.')
  if (file.size > maxBytes.value) {
    return new ApiError(0, 'FILE_TOO_LARGE', `파일이 너무 큽니다: ${formatBytes(file.size)} (최대 ${formatBytes(maxBytes.value)})`,
      { maxBytes: maxBytes.value, actualBytes: file.size })
  }
  return null
}

async function upload(files: FileList | File[] | null | undefined) {
  const list = files ? [...files] : []
  if (!list.length) return
  uploadError.value = null
  notice.value = ''
  uploading.value = true
  try {
    for (const f of list) {
      const bad = clientCheck(f)
      if (bad) {
        uploadError.value = bad
        continue
      }
      try {
        const d = await documentsApi.upload(f, list.length === 1 ? title.value : undefined)
        notice.value = `“${d.title}” 업로드됨. 처리 중…`
        page.value = 0
        await load()
        poll(d.id)
      } catch (e) {
        uploadError.value = asApiError(e)
      }
    }
    title.value = ''
  } finally {
    uploading.value = false
    if (fileInput.value) fileInput.value.value = ''
  }
}

function onDrop(ev: DragEvent) {
  dragOver.value = false
  upload(ev.dataTransfer?.files)
}

async function remove(d: DocumentResponse) {
  if (!confirm(`“${d.title}” 자료를 삭제할까요?\n청크도 함께 지워집니다. 이미 만든 요약본·족보·문제는 남습니다.`)) return
  try {
    await documentsApi.remove(d.id)
    if (chunkDoc.value?.id === d.id) chunkDoc.value = null
    await load()
  } catch (e) {
    error.value = asApiError(e)
  }
}

// 청크 보기
const chunkDoc = ref<DocumentResponse | null>(null)
const chunks = ref<Page<ChunkResponse> | null>(null)
const chunkPage = ref(0)
const chunkError = ref<ApiError | null>(null)

async function showChunks(d: DocumentResponse, p = 0) {
  chunkDoc.value = d
  chunkPage.value = p
  chunkError.value = null
  try {
    chunks.value = await documentsApi.chunks(d.id, p, 20)
  } catch (e) {
    chunks.value = null
    chunkError.value = asApiError(e)
  }
}

function lastPage(p: Page<unknown>) {
  return Math.max(0, Math.ceil(p.totalElements / p.size) - 1)
}

onMounted(load)
onBeforeUnmount(() => {
  for (const t of timers.values()) clearTimeout(t)
  timers.clear()
})
</script>

<template>
  <section>
    <h2>자료</h2>

    <div
      class="dropzone"
      :class="{ over: dragOver }"
      @dragover.prevent="dragOver = true"
      @dragleave.prevent="dragOver = false"
      @drop.prevent="onDrop"
    >
      <p><strong>여기에 파일을 끌어다 놓거나</strong> 아래에서 고르세요.</p>
      <p class="muted">
        PDF(.pdf) · Markdown(.md, .markdown) · 텍스트(.txt, UTF-8) · 최대 {{ formatBytes(maxBytes) }} · 같은 파일은 한 번만 올라갑니다
      </p>
      <div class="row">
        <input ref="fileInput" type="file" accept=".pdf,.md,.markdown,.txt" multiple @change="upload(($event.target as HTMLInputElement).files)" />
        <label class="field inline">
          제목(선택, 파일 하나일 때)
          <input v-model="title" type="text" maxlength="200" placeholder="없으면 파일 이름" />
        </label>
      </div>
      <p v-if="uploading" class="muted">올리는 중…</p>
    </div>
    <p v-if="notice" class="notice">{{ notice }}</p>
    <ErrorBox :error="uploadError" @close="uploadError = null" />
    <ErrorBox :error="error" @close="error = null" />

    <table v-if="docs && docs.items.length" class="table">
      <thead>
        <tr><th>ID</th><th>제목</th><th>파일</th><th>크기</th><th>상태</th><th>청크/쪽</th><th>올린 시각</th><th></th></tr>
      </thead>
      <tbody>
        <tr v-for="d in docs.items" :key="d.id">
          <td>{{ d.id }}</td>
          <td>{{ d.title }}</td>
          <td><span class="muted">{{ d.originalFilename }}<br />{{ d.mediaType }}</span></td>
          <td>{{ formatBytes(d.sizeBytes) }}</td>
          <td>
            <span class="badge" :class="`st-${d.status}`">{{ STATUS_LABEL[d.status] ?? d.status }}</span>
            <div v-if="d.failureCode" class="small bad-text">{{ FAILURE_LABEL[d.failureCode] ?? d.failureCode }}</div>
          </td>
          <td>{{ d.chunkCount ?? '-' }} / {{ d.pageCount ?? '-' }}</td>
          <td class="small">{{ formatDateTime(d.createdAt) }}</td>
          <td class="actions">
            <button type="button" :disabled="d.status !== 'READY'" @click="showChunks(d)">청크 보기</button>
            <button type="button" class="danger" @click="remove(d)">삭제</button>
          </td>
        </tr>
      </tbody>
    </table>
    <p v-else-if="docs" class="muted">아직 올린 자료가 없습니다.</p>
    <div v-if="docs && docs.totalElements > PAGE_SIZE" class="pager">
      <button type="button" :disabled="page === 0" @click="page--; load()">이전</button>
      <span>{{ page + 1 }} / {{ lastPage(docs) + 1 }}</span>
      <button type="button" :disabled="page >= lastPage(docs)" @click="page++; load()">다음</button>
    </div>

    <section v-if="chunkDoc" class="panel">
      <div class="panel-head">
        <h3>“{{ chunkDoc.title }}” 청크</h3>
        <button type="button" class="link" @click="chunkDoc = null">닫기</button>
      </div>
      <ErrorBox :error="chunkError" @close="chunkError = null" />
      <template v-if="chunks">
        <div v-for="c in chunks.items" :key="c.id" class="chunk">
          <div class="muted small">
            #{{ c.seq }} · 청크 ID {{ c.id }}<span v-if="c.page != null"> · p.{{ c.page }}</span>
            <span v-if="c.headingPath"> · {{ c.headingPath }}</span> · {{ c.charCount }}자
          </div>
          <pre class="chunk-content">{{ c.content }}</pre>
        </div>
        <div class="pager">
          <button type="button" :disabled="chunkPage === 0" @click="showChunks(chunkDoc, chunkPage - 1)">이전</button>
          <span>{{ chunkPage + 1 }} / {{ lastPage(chunks) + 1 }} (총 {{ chunks.totalElements }}개)</span>
          <button type="button" :disabled="chunkPage >= lastPage(chunks)" @click="showChunks(chunkDoc, chunkPage + 1)">다음</button>
        </div>
      </template>
    </section>
  </section>
</template>
