<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { documentsApi } from '../api/endpoints'
import { asApiError, type ApiError } from '../api/client'
import type { DocumentResponse } from '../api/types'
import ErrorBox from './ErrorBox.vue'

const MAX = 10
const selected = defineModel<number[]>({ required: true })
const docs = ref<DocumentResponse[]>([])
const error = ref<ApiError | null>(null)
const loading = ref(true)

onMounted(async () => {
  try {
    docs.value = (await documentsApi.list(0, 100, 'READY')).items
  } catch (e) {
    error.value = asApiError(e)
  } finally {
    loading.value = false
  }
})

function toggle(id: number, on: boolean) {
  const set = new Set(selected.value)
  if (on) set.add(id)
  else set.delete(id)
  selected.value = [...set]
}
</script>

<template>
  <fieldset class="picker">
    <legend>자료 선택 (준비된 자료, 최대 {{ MAX }}개)</legend>
    <ErrorBox :error="error" @close="error = null" />
    <p v-if="loading" class="muted">불러오는 중…</p>
    <p v-else-if="!docs.length && !error" class="muted">
      준비된 자료가 없습니다. <RouterLink to="/documents">자료</RouterLink>에서 먼저 올려 주세요.
    </p>
    <label v-for="d in docs" :key="d.id" class="check">
      <input
        type="checkbox"
        :checked="selected.includes(d.id)"
        :disabled="!selected.includes(d.id) && selected.length >= MAX"
        @change="toggle(d.id, ($event.target as HTMLInputElement).checked)"
      />
      {{ d.title }} <span class="muted">#{{ d.id }} · 청크 {{ d.chunkCount ?? '-' }}</span>
    </label>
  </fieldset>
</template>
