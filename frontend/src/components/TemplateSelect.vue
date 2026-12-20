<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { templatesApi } from '../api/endpoints'
import { asApiError, type ApiError } from '../api/client'
import type { TemplateKind, TemplateResponse } from '../api/types'
import ErrorBox from './ErrorBox.vue'

const props = defineProps<{ kind: TemplateKind }>()
const model = defineModel<number | null>({ required: true })
const templates = ref<TemplateResponse[]>([])
const error = ref<ApiError | null>(null)

onMounted(async () => {
  try {
    templates.value = (await templatesApi.list(props.kind)).items
  } catch (e) {
    error.value = asApiError(e)
  }
})
</script>

<template>
  <label class="field">
    양식 (선택)
    <select v-model="model">
      <option :value="null">기본 양식</option>
      <option v-for="t in templates" :key="t.id" :value="t.id">{{ t.name }}</option>
    </select>
  </label>
  <ErrorBox :error="error" @close="error = null" />
</template>
