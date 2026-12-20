<script setup lang="ts">
import type { AttemptResponse, QuestionView } from '../api/types'
import { GRADED_BY_LABEL } from '../lib/format'
import CitationList from './CitationList.vue'

defineProps<{ result: AttemptResponse; question: QuestionView }>()
</script>

<template>
  <div class="attempt-result" :class="result.correct ? 'ok' : 'bad'">
    <h4>
      {{ result.correct ? '정답' : '오답' }}
      <span class="score">{{ result.score }} / {{ result.maxScore }}점</span>
      <span class="badge">{{ GRADED_BY_LABEL[result.gradedBy] ?? result.gradedBy }}</span>
    </h4>

    <div v-if="result.correctAnswer" class="correct-answer">
      <strong v-if="result.correctAnswer.selectedIndex != null || result.correctAnswer.text">정답: </strong>
      <template v-if="result.correctAnswer.selectedIndex != null">
        {{ result.correctAnswer.selectedIndex + 1 }}번
        <span v-if="question.options">“{{ question.options[result.correctAnswer.selectedIndex] }}”</span>
      </template>
      <template v-else-if="result.correctAnswer.text">{{ result.correctAnswer.text }}</template>
      <span v-if="result.correctAnswer.acceptedAnswers?.length" class="muted">
        (인정 답: {{ result.correctAnswer.acceptedAnswers.join(', ') }})
      </span>
      <div v-if="result.correctAnswer.modelAnswer" class="model-answer">
        <strong>모범 답안</strong>
        <p class="pre">{{ result.correctAnswer.modelAnswer }}</p>
      </div>
    </div>

    <table v-if="result.criteria?.length" class="table">
      <thead><tr><th>채점 기준</th><th>점수</th><th>의견</th></tr></thead>
      <tbody>
        <tr v-for="(c, i) in result.criteria" :key="i">
          <td>{{ c.criterion }}</td>
          <td>{{ c.score }} / {{ c.points }}</td>
          <td>{{ c.feedback }}</td>
        </tr>
      </tbody>
    </table>

    <div v-if="result.explanation">
      <strong>해설</strong>
      <p class="pre">{{ result.explanation }}</p>
    </div>

    <div>
      <strong>근거</strong>
      <CitationList :citations="result.citations ?? []" />
    </div>

    <p v-if="result.review" class="review-info">
      복습 상자 <strong>{{ result.review.box }}</strong>
      · 다음 복습일 <strong>{{ result.review.dueDate }}</strong>
      · 틀린 횟수 {{ result.review.wrongCount }}
      <span v-if="result.review.status === 'MASTERED'" class="badge ok">졸업</span>
    </p>
  </div>
</template>
