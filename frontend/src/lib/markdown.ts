// 모델이 만든 Markdown 을 안전하게 HTML 로 바꾼다.
// - markdown-it: html 끔, 링크·이미지·자동 링크·참조 정의 끔 (외부 요청·스크립트 URL 차단)
// - 각주 [^n] 는 직접 처리해 버튼으로 바꾸고, 정의 줄은 본문에서 떼어 근거(Citation)와 짝짓는다
// - 마지막에 DOMPurify 로 허용 태그·속성만 남긴다
import MarkdownIt from 'markdown-it'
import DOMPurify from 'dompurify'
import type { Citation } from '../api/types'

const md = new MarkdownIt({ html: false, linkify: false, typographer: false, breaks: false })
md.disable(['link', 'image', 'autolink', 'reference'])

const OPEN = '\uE000'
const CLOSE = '\uE001'

const ALLOWED_TAGS = [
  'p', 'h1', 'h2', 'h3', 'h4', 'h5', 'h6', 'ul', 'ol', 'li', 'strong', 'em', 's', 'del', 'code', 'pre', 'blockquote',
  'table', 'thead', 'tbody', 'tr', 'th', 'td', 'hr', 'br', 'sup', 'button',
]
const ALLOWED_ATTR = ['class', 'type', 'data-fn', 'start', 'aria-label']

export interface Footnote {
  n: number
  text: string
  citation: Citation | null
}

export interface RenderedMarkdown {
  html: string
  footnotes: Footnote[]
}

/** 서버 Footnotes.describe 와 같은 문자열 (MarkdownText.inline 포함). */
function inline(s: string | null | undefined): string {
  if (s == null) return ''
  return s.replace(/\r/g, ' ').replace(/\n/g, ' ').replace(/</g, '&lt;').trim()
}

export function describeCitation(c: Citation): string {
  let s = inline(c.documentTitle)
  if (c.page != null) s += `, p.${c.page}`
  else if (c.headingPath != null) s += `, ${inline(c.headingPath)}`
  return `${s}, "${inline(c.quote)}"`
}

/** 정의 줄 문자열과 근거를 짝짓는다. 정확히 같으면 우선, 아니면 인용문이 들어 있는 근거. */
export function matchCitation(text: string, citations: Citation[]): Citation | null {
  const exact = citations.find((c) => describeCitation(c) === text)
  if (exact) return exact
  return citations.find((c) => c.quote && text.includes(`"${inline(c.quote)}"`)) ?? null
}

export function sanitizeHtml(html: string): string {
  return DOMPurify.sanitize(html, { ALLOWED_TAGS, ALLOWED_ATTR, ALLOW_DATA_ATTR: false })
}

export function renderMarkdown(markdown: string, citations: Citation[] = []): RenderedMarkdown {
  // 표시용 내부 문자를 입력에서 먼저 지운다
  let src = (markdown ?? '').replace(/[\uE000\uE001]/g, '')

  const defs = new Map<number, string>()
  // 정의는 보통 줄 맨 앞에 있지만, 양식에서 {{sources}} 를 줄 중간에 두면 "출처: [^1]: …" 처럼 앞에 글이 붙는다
  src = src.replace(/\[\^(\d+)\]:[ \t]?(.*)$/gm, (_m, n: string, text: string) => {
    defs.set(Number(n), text.trim())
    return ''
  })
  src = src.replace(/\[\^(\d+)\]/g, (m, n: string) => (defs.has(Number(n)) ? `${OPEN}${n}${CLOSE}` : m))

  let html = md.render(src)
  html = html.replace(
    new RegExp(`${OPEN}(\\d+)${CLOSE}`, 'g'),
    (_m, n: string) => `<sup><button type="button" class="fn-ref" data-fn="${n}" aria-label="근거 ${n}">[${n}]</button></sup>`,
  )

  const footnotes = [...defs.entries()]
    .sort((a, b) => a[0] - b[0])
    .map(([n, text]) => ({ n, text, citation: matchCitation(text, citations) }))

  return { html: sanitizeHtml(html), footnotes }
}

export function uniqueCitations(list: Citation[]): Citation[] {
  const seen = new Set<string>()
  const out: Citation[] = []
  for (const c of list) {
    const key = `${c.chunkId}\u0000${c.quote}`
    if (!seen.has(key)) {
      seen.add(key)
      out.push(c)
    }
  }
  return out
}
