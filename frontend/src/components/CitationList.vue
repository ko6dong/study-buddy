<script setup lang="ts">
import type { Citation } from '../api/types'
import { showCitation } from '../lib/store'
import { citationLocation } from '../lib/format'

defineProps<{ citations: Citation[] }>()
</script>

<template>
  <ol v-if="citations.length" class="citation-list">
    <li v-for="(c, i) in citations" :key="`${c.chunkId}-${i}`">
      <button type="button" class="link" @click="showCitation(c, `[${i + 1}]`)">
        {{ c.documentTitle }}<span v-if="citationLocation(c)">, {{ citationLocation(c) }}</span>
      </button>
      <span class="muted"> “{{ c.quote }}”</span>
    </li>
  </ol>
  <p v-else class="muted">근거 없음</p>
</template>
