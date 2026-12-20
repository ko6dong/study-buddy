<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { quizzesApi } from '../api/endpoints'
import { asApiError, type ApiError } from '../api/client'
import type { Answer, AttemptResponse, QuestionView } from '../api/types'
import { DIFFICULTY_LABEL, TYPE_LABEL } from '../lib/format'
import ErrorBox from './ErrorBox.vue'
import AttemptResult from './AttemptResult.vue'

const props = defineProps<{ question: QuestionView; label?: string }>()
const emit = defineEmits<{ graded: [result: AttemptResponse] }>()

const selectedIndex = ref<number | null>(null)
const text = ref('')
const submitting = ref(false)
const error = ref<ApiError | null>(null)
const result = ref<AttemptResponse | null>(null)

watch(
  () => props.question.id,
  () => {
    selectedIndex.value = null
    text.value = ''
    error.value = null
    result.value = null
  },
)

const maxLen = computed(() => (props.question.type === 'ESSAY' ? 5000 : 200))
const canSubmit = computed(() =>
  props.question.type === 'MULTIPLE_CHOICE' ? selectedIndex.value !== null : text.value.trim().length > 0,
)

async function submit() {
  if (!canSubmit.value || submitting.value) return
  const answer: Answer =
    props.question.type === 'MULTIPLE_CHOICE' ? { selectedIndex: selectedIndex.value as number } : { text: text.value }
  submitting.value = true
  error.value = null
  try {
    result.value = await quizzesApi.submit(props.question.id, answer)
    emit('graded', result.value)
  } catch (e) {
    error.value = asApiError(e)
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <div class="question">
    <div class="question-meta">
      <span v-if="label">{{ label }}</span>
      <span class="badge">{{ TYPE_LABEL[question.type] ?? question.type }}</span>
      <span v-if="question.difficulty" class="badge">{{ DIFFICULTY_LABEL[question.difficulty] }}</span>
    </div>
    <p class="stem pre">{{ question.stem }}</p>

    <form @submit.prevent="submit">
      <div v-if="question.type === 'MULTIPLE_CHOICE' && question.options" class="options">
        <label v-for="(o, i) in question.options" :key="i" class="check option">
          <input v-model="selectedIndex" type="radio" :name="`q-${question.id}`" :value="i" :disabled="!!result" />
          {{ i + 1 }}. {{ o }}
        </label>
      </div>
      <template v-else-if="question.type === 'SHORT_ANSWER'">
        <input v-model="text" class="wide" type="text" :maxlength="maxLen" placeholder="답을 입력하세요" :disabled="!!result" />
      </template>
      <template v-else>
        <div v-if="question.rubric?.length" class="rubric">
          <strong>채점 기준</strong>
          <ul><li v-for="(r, i) in question.rubric" :key="i">{{ r.criterion }} ({{ r.points }}점)</li></ul>
        </div>
        <textarea v-model="text" class="wide" rows="6" :maxlength="maxLen" placeholder="답안을 쓰세요" :disabled="!!result"></textarea>
        <div class="muted small">{{ text.length }} / {{ maxLen }}자</div>
      </template>
      <button v-if="!result" type="submit" class="primary" :disabled="!canSubmit || submitting">
        {{ submitting ? '채점 중…' : '제출' }}
      </button>
    </form>

    <ErrorBox :error="error" @close="error = null" />
    <AttemptResult v-if="result" :result="result" :question="question" />
  </div>
</template>
