<script setup lang="ts">
import { computed } from 'vue'
import type { ApiError } from '../api/client'

const props = defineProps<{ error: ApiError | null }>()
defineEmits<{ close: [] }>()

const LABELS: Record<string, string> = {
  existingDocumentId: '이미 있는 자료 ID',
  documentIds: '준비되지 않은 자료 ID',
  unknownPlaceholders: '쓸 수 없는 자리표시자',
  allowedPlaceholders: '쓸 수 있는 자리표시자',
  requiredAnyOf: '이 중 하나 이상 필요',
  discardReasons: '버린 이유',
  maxBytes: '최대 크기(바이트)',
  actualBytes: '실제 크기(바이트)',
}

const extra = computed(() => {
  if (!props.error) return []
  return Object.entries(props.error.details)
    .filter(([k]) => k !== 'fieldErrors')
    .map(([k, v]) => ({
      key: k,
      label: LABELS[k] ?? k,
      value: Array.isArray(v)
        ? v.map((x) => (typeof x === 'object' ? JSON.stringify(x) : String(x))).join(', ') || '(없음)'
        : typeof v === 'object' && v !== null
          ? Object.entries(v as Record<string, unknown>).map(([a, b]) => `${a}: ${String(b)}`).join(', ')
          : String(v),
    }))
})
</script>

<template>
  <div v-if="error" class="error-box" role="alert">
    <div class="error-head">
      <strong>{{ error.detail }}</strong>
      <button type="button" class="link" aria-label="닫기" @click="$emit('close')">닫기</button>
    </div>
    <div class="error-code">
      오류 코드 <code>{{ error.code }}</code><span v-if="error.status"> · HTTP {{ error.status }}</span>
    </div>
    <ul v-if="error.fieldErrors.length" class="field-errors">
      <li v-for="(f, i) in error.fieldErrors" :key="i"><code>{{ f.field }}</code>: {{ f.reason }}</li>
    </ul>
    <dl v-if="extra.length" class="error-details">
      <template v-for="d in extra" :key="d.key">
        <dt>{{ d.label }}</dt>
        <dd>{{ d.value }}</dd>
      </template>
    </dl>
  </div>
</template>
