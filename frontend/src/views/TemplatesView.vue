<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { templatesApi } from '../api/endpoints'
import { asApiError, type ApiError } from '../api/client'
import type { TemplateKind, TemplateResponse } from '../api/types'
import { formatDateTime } from '../lib/format'
import ErrorBox from '../components/ErrorBox.vue'

// 서버 TemplateKind 와 같은 목록 (R21)
const COMMON = ['title', 'generatedAt', 'sources']
const CONTENT: Record<TemplateKind, string[]> = {
  SUMMARY: ['sections'],
  CHEATSHEET: ['definitions', 'formulas', 'comparisons', 'pitfalls', 'expectedQuestions'],
}
const KIND_LABEL: Record<TemplateKind, string> = { SUMMARY: '요약본', CHEATSHEET: '족보' }
const SAMPLE: Record<TemplateKind, string> = {
  SUMMARY: '# {{title}}\n\n{{sections}}\n\n---\n생성 시각: {{generatedAt}}\n\n{{sources}}\n',
  CHEATSHEET: '# {{title}}\n\n## 용어\n{{definitions}}\n\n## 함정\n{{pitfalls}}\n\n## 예상 문제\n{{expectedQuestions}}\n',
}

const filter = ref<'' | TemplateKind>('')
const list = ref<TemplateResponse[]>([])
const error = ref<ApiError | null>(null)
const formError = ref<ApiError | null>(null)
const notice = ref('')

const editing = ref<TemplateResponse | null>(null)
const formOpen = ref(false)
const kind = ref<TemplateKind>('SUMMARY')
const name = ref('')
const content = ref('')
const saving = ref(false)

const allowed = computed(() => [...COMMON, ...CONTENT[kind.value]])
const bytes = computed(() => new TextEncoder().encode(content.value).length)

async function load() {
  try {
    list.value = (await templatesApi.list(filter.value || undefined)).items
    error.value = null
  } catch (e) {
    error.value = asApiError(e)
  }
}

function openNew() {
  editing.value = null
  kind.value = 'SUMMARY'
  name.value = ''
  content.value = SAMPLE.SUMMARY
  formError.value = null
  formOpen.value = true
}

function openEdit(t: TemplateResponse) {
  editing.value = t
  kind.value = t.kind
  name.value = t.name
  content.value = t.content
  formError.value = null
  formOpen.value = true
}

function ph(p: string) {
  return `{{${p}}}`
}

function insert(p: string) {
  content.value += ph(p)
}

/** 새 양식은 등록(POST), 기존 양식은 수정(PUT, ID 유지). 수정이 실패하면 서버의 양식은 그대로다. */
async function save() {
  saving.value = true
  formError.value = null
  notice.value = ''
  const req = { kind: kind.value, name: name.value, content: content.value }
  try {
    const old = editing.value
    const t = old ? await templatesApi.update(old.id, req) : await templatesApi.create(req)
    notice.value = old ? `양식 “${t.name}”을 수정했습니다.` : `양식 “${t.name}”을 등록했습니다.`
    formOpen.value = false
    editing.value = null
    await load()
  } catch (e) {
    formError.value = asApiError(e)
    await load()
  } finally {
    saving.value = false
  }
}

async function remove(t: TemplateResponse) {
  if (!confirm(`양식 “${t.name}”을 삭제할까요?`)) return
  try {
    await templatesApi.remove(t.id)
    await load()
  } catch (e) {
    error.value = asApiError(e)
  }
}

onMounted(load)
</script>

<template>
  <section>
    <div class="panel-head">
      <h2>양식</h2>
      <div class="row">
        <select v-model="filter" @change="load">
          <option value="">전체</option>
          <option value="SUMMARY">요약본</option>
          <option value="CHEATSHEET">족보</option>
        </select>
        <button type="button" class="primary" @click="openNew">새 양식</button>
      </div>
    </div>
    <p v-if="notice" class="notice">{{ notice }}</p>
    <ErrorBox :error="error" @close="error = null" />

    <form v-if="formOpen" class="card" @submit.prevent="save">
      <h3>{{ editing ? `양식 수정: ${editing.name}` : '새 양식' }}</h3>
      <p v-if="editing" class="muted small">양식 ID(#{{ editing.id }})는 그대로이고, 이 양식으로 이미 만든 결과물은 바뀌지 않습니다. 종류는 바꿀 수 없습니다.</p>
      <div class="row">
        <label class="field inline">
          종류
          <select v-model="kind" :disabled="!!editing">
            <option value="SUMMARY">요약본</option>
            <option value="CHEATSHEET">족보</option>
          </select>
        </label>
        <label class="field inline grow">
          이름 (1~100자, 종류 안에서 유일)
          <input v-model="name" type="text" maxlength="100" required />
        </label>
      </div>
      <div class="placeholders">
        자리표시자:
        <button v-for="p in allowed" :key="p" type="button" class="chip" :class="{ content: CONTENT[kind].includes(p) }" @click="insert(p)">
          {{ ph(p) }}
        </button>
        <div class="muted small">
          굵은 것(내용 자리표시자) 중 하나 이상이 있어야 합니다. <code v-text="ph('sources')"></code>는 각주 목록이라 줄 맨 앞에 따로 두세요.
        </div>
      </div>
      <label class="field">
        내용 (Markdown, 최대 20,480바이트 · 지금 {{ bytes }}바이트)
        <textarea v-model="content" rows="12" class="wide mono" required></textarea>
      </label>
      <ErrorBox :error="formError" @close="formError = null" />
      <div class="row">
        <button type="submit" class="primary" :disabled="saving">{{ saving ? '저장 중…' : '저장' }}</button>
        <button type="button" @click="formOpen = false">취소</button>
      </div>
    </form>

    <p v-if="!list.length" class="muted">등록된 양식이 없습니다.</p>
    <div v-for="t in list" :key="t.id" class="card template">
      <div class="panel-head">
        <div>
          <span class="badge">{{ KIND_LABEL[t.kind] }}</span>
          <strong>{{ t.name }}</strong>
          <span class="muted small"> #{{ t.id }} · {{ formatDateTime(t.createdAt) }}</span>
        </div>
        <div class="row">
          <button type="button" @click="openEdit(t)">수정</button>
          <button type="button" class="danger" @click="remove(t)">삭제</button>
        </div>
      </div>
      <pre class="chunk-content">{{ t.content }}</pre>
    </div>
  </section>
</template>
