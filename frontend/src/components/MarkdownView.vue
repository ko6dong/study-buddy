<script setup lang="ts">
import { computed } from 'vue'
import type { Citation } from '../api/types'
import { renderMarkdown } from '../lib/markdown'
import { showCitation } from '../lib/store'

const props = defineProps<{ markdown: string; citations: Citation[] }>()

const rendered = computed(() => renderMarkdown(props.markdown, props.citations))

function open(n: number) {
  const f = rendered.value.footnotes.find((x) => x.n === n)
  showCitation(f?.citation ?? null, `[${n}]`)
}

function onClick(ev: MouseEvent) {
  const el = (ev.target as HTMLElement | null)?.closest('[data-fn]')
  if (el) open(Number(el.getAttribute('data-fn')))
}

function decode(s: string) {
  return s.replace(/&lt;/g, '<')
}
</script>

<template>
  <div class="markdown-view">
    <!-- renderMarkdown: html 끈 markdown-it + DOMPurify 결과만 넣는다 -->
    <article class="markdown" @click="onClick" v-html="rendered.html"></article>
    <section v-if="rendered.footnotes.length" class="footnotes">
      <h4>근거</h4>
      <ol>
        <li v-for="f in rendered.footnotes" :key="f.n" :value="f.n">
          <button type="button" class="link" @click="open(f.n)">{{ decode(f.text) }}</button>
          <span v-if="!f.citation" class="muted"> (원문 연결 없음)</span>
        </li>
      </ol>
    </section>
  </div>
</template>
