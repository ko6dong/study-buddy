// 근거 인용문을 청크 원문에서 찾는다 (R12).
// 서버는 quote 를 정규화(NFKC, 연속 공백 → 공백 하나, 앞뒤 공백 제거)해 저장하므로 원문과 글자가 다를 수 있다
// (예: 줄을 넘는 인용문은 원문의 "\n" 이 공백 하나가 된다). 양쪽을 같은 방식으로 정규화해 비교하고,
// 정규화 문자열의 위치를 원문 위치로 되돌리는 표를 함께 만들어 원문 구간을 돌려준다.

interface Normalized {
  text: string
  /** text[i] 가 나온 원문 구간 [start, end) */
  start: number[]
  end: number[]
}

const WHITESPACE = /\s/u

function normalizeWithMap(s: string): Normalized {
  const out: string[] = []
  const start: number[] = []
  const end: number[] = []
  let i = 0
  for (const cp of s) {
    const from = i
    const to = i + cp.length
    i = to
    const normalized = cp.normalize('NFKC')
    // UTF-16 단위로 넣어야 text 의 인덱스와 표가 맞는다 (서로게이트 쌍은 두 칸).
    for (let k = 0; k < normalized.length; k++) {
      const ch = normalized[k]
      if (WHITESPACE.test(ch)) {
        if (out.length === 0) continue // 앞 공백 제거
        if (out[out.length - 1] === ' ') {
          end[end.length - 1] = to // 연속 공백은 하나로 (구간만 늘린다)
          continue
        }
        out.push(' ')
      } else {
        out.push(ch)
      }
      start.push(from)
      end.push(to)
    }
  }
  return { text: out.join(''), start, end }
}

/** 서버와 같은 근거 정규화 (R12). */
export function normalizeCitation(s: string): string {
  return normalizeWithMap(s).text.trimEnd()
}

/** 원문에서 인용문 구간 [start, end) 을 찾는다. 공백 차이·NFKC 차이는 무시한다. 없으면 null. */
export function findQuoteRange(content: string, quote: string): { start: number; end: number } | null {
  const q = normalizeCitation(quote)
  if (!q) return null
  const n = normalizeWithMap(content)
  const at = n.text.indexOf(q)
  if (at < 0) return null
  return { start: n.start[at], end: n.end[at + q.length - 1] }
}

/** 청크 원문을 인용문 앞·인용문(원문 그대로)·뒤로 나눈다. 못 찾으면 hit 은 빈 문자열. */
export function splitByQuote(content: string, quote: string): { before: string; hit: string; after: string } {
  const r = quote ? findQuoteRange(content, quote) : null
  if (!r) return { before: content, hit: '', after: '' }
  return { before: content.slice(0, r.start), hit: content.slice(r.start, r.end), after: content.slice(r.end) }
}
