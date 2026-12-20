import { describe, expect, it } from 'vitest'
import { createApp, nextTick } from 'vue'
import type { Citation } from '../api/types'
import { describeCitation, matchCitation, renderMarkdown, sanitizeHtml } from './markdown'
import { openedCitation } from './store'
import MarkdownView from '../components/MarkdownView.vue'

const c1: Citation = {
  chunkId: 5001, documentId: 12, documentTitle: '운영체제 3장', page: 2, headingPath: null, quote: '프로세스는 실행 중인 프로그램',
}
const c2: Citation = {
  chunkId: 5002, documentId: 12, documentTitle: 'OS 노트', page: null, headingPath: '1장 > 교착상태', quote: '순환 대기 <조건>',
}

const MD = [
  '# 운영체제 3장 요약',
  '',
  '- 프로세스는 실행 중인 프로그램이다.[^1]',
  '- 교착상태 조건[^2][^1]',
  '',
  '[^1]: 운영체제 3장, p.2, "프로세스는 실행 중인 프로그램"',
  '[^2]: OS 노트, 1장 > 교착상태, "순환 대기 &lt;조건>"',
  '',
].join('\n')

describe('근거 각주', () => {
  it('서버와 같은 형식으로 근거를 설명한다', () => {
    expect(describeCitation(c1)).toBe('운영체제 3장, p.2, "프로세스는 실행 중인 프로그램"')
    expect(describeCitation(c2)).toBe('OS 노트, 1장 > 교착상태, "순환 대기 &lt;조건>"')
  })

  it('각주 참조는 버튼으로, 정의는 본문에서 떼어 근거와 짝짓는다', () => {
    const r = renderMarkdown(MD, [c1, c2])
    expect(r.html).toContain('<button type="button" class="fn-ref" data-fn="1"')
    expect(r.html).toContain('data-fn="2"')
    expect(r.html).not.toContain('[^1]:')
    expect(r.footnotes.map((f) => [f.n, f.citation?.chunkId])).toEqual([[1, 5001], [2, 5002]])
  })

  it('정의가 없는 [^n] 은 글자 그대로 둔다', () => {
    const r = renderMarkdown('본문[^9]', [])
    expect(r.html).toContain('[^9]')
    expect(r.html).not.toContain('fn-ref')
  })

  it('짝이 없으면 citation 은 null', () => {
    expect(matchCitation('다른 자료, "없는 문장"', [c1])).toBeNull()
  })

  it('각주 버튼을 누르면 그 근거를 연다', async () => {
    const el = document.createElement('div')
    document.body.appendChild(el)
    const app = createApp(MarkdownView, { markdown: MD, citations: [c1, c2] })
    app.mount(el)
    await nextTick()
    const btn = el.querySelector<HTMLButtonElement>('.markdown [data-fn="2"]')
    expect(btn).not.toBeNull()
    btn!.click()
    expect(openedCitation.value?.citation?.chunkId).toBe(5002)
    expect(openedCitation.value?.label).toBe('[2]')
    expect(el.querySelectorAll('.footnotes li')).toHaveLength(2)
    app.unmount()
  })
})

describe('Markdown 정화', () => {
  it('원시 HTML·스크립트는 글자로만 나온다', () => {
    const r = renderMarkdown('안녕 <script>alert(1)</script> <img src=x onerror=alert(1)>\n\n<div onclick="x()">블록</div>')
    expect(r.html).not.toMatch(/<script|<img|<div/i)
    const box = document.createElement('div')
    box.innerHTML = r.html
    expect(box.querySelectorAll('script, img, div, [onerror], [onclick]')).toHaveLength(0)
    expect(box.textContent).toContain('<script>alert(1)</script>')
  })

  it('링크·이미지는 만들지 않는다 (javascript: 포함)', () => {
    const r = renderMarkdown('[누르기](javascript:alert(1)) ![x](http://example.com/a.png) <http://example.com>')
    expect(r.html).not.toMatch(/<a |<img|href=/i)
  })

  it('표·목록·강조는 남긴다', () => {
    const r = renderMarkdown('**굵게** _기울임_\n\n| a | b |\n|---|---|\n| 1 | 2 |\n')
    expect(r.html).toContain('<strong>굵게</strong>')
    expect(r.html).toContain('<table>')
  })

  it('sanitizeHtml 은 허용하지 않은 태그·속성을 지운다', () => {
    const out = sanitizeHtml('<p onclick="x()">a</p><iframe src="x"></iframe><a href="javascript:x">b</a><button data-fn="1" onmouseover="y()">[1]</button>')
    expect(out).toBe('<p>a</p>b<button data-fn="1">[1]</button>')
  })

  it('입력 안의 내부 표시 문자로 가짜 버튼을 만들 수 없다', () => {
    const r = renderMarkdown('가짜 \uE0001\uE001 버튼\n\n[^1]: x')
    expect(r.html).not.toContain('fn-ref')
  })
})

describe('양식에서 {{sources}} 를 줄 중간에 둔 경우', () => {
  it('"출처: [^1]: …" 같은 정의도 떼어 내고 짝짓는다', () => {
    const md = '- 문장[^1]\n\n출처: [^1]: 운영체제 3장, p.2, "프로세스는 실행 중인 프로그램" · 2026-12-20T10:00+09:00\n'
    const r = renderMarkdown(md, [c1])
    expect(r.html).toContain('data-fn="1"')
    expect(r.html).not.toContain('[^1]')
    expect(r.footnotes[0].citation?.chunkId).toBe(5001)
  })
})
