import { describe, expect, it } from 'vitest'
import { findQuoteRange, normalizeCitation, splitByQuote } from './quote'

describe('normalizeCitation', () => {
  it('NFKC, 연속 공백을 하나로, 앞뒤 공백 제거 (서버 TextNormalizer.citation 과 같음)', () => {
    expect(normalizeCitation('  교착상태는\n\t상호  배제 ')).toBe('교착상태는 상호 배제')
    expect(normalizeCitation('ＡＢＣ１２３')).toBe('ABC123')
  })
})

describe('splitByQuote', () => {
  it('여러 줄에 걸친 인용문도 원문 구간 그대로 강조한다', () => {
    const content = '머리말.\n교착상태는 상호 배제,\n점유 대기,  비선점이 모두 성립할 때 생긴다.\n끝.'
    const quote = '상호 배제, 점유 대기, 비선점이' // 서버가 저장한 정규화 문자열
    const p = splitByQuote(content, quote)
    expect(p.hit).toBe('상호 배제,\n점유 대기,  비선점이')
    expect(p.before + p.hit + p.after).toBe(content)
    expect(p.before).toBe('머리말.\n교착상태는 ')
  })

  it('정확히 같은 인용문은 그대로 찾는다', () => {
    const p = splitByQuote('가나다 라마바 사아자', '라마바')
    expect(p).toEqual({ before: '가나다 ', hit: '라마바', after: ' 사아자' })
  })

  it('전각 문자 차이(NFKC)도 무시하고 원문 글자를 돌려준다', () => {
    const p = splitByQuote('식은 Ｆ＝ｍａ 이다', 'F=ma')
    expect(p.hit).toBe('Ｆ＝ｍａ')
  })

  it('인용문이 원문에 없거나 비어 있으면 강조하지 않는다', () => {
    expect(splitByQuote('가나다', '없는 문장')).toEqual({ before: '가나다', hit: '', after: '' })
    expect(splitByQuote('가나다', '')).toEqual({ before: '가나다', hit: '', after: '' })
    expect(findQuoteRange('가나다', '   ')).toBeNull()
  })

  it('서로게이트 쌍(이모지)이 있어도 위치가 어긋나지 않는다', () => {
    const p = splitByQuote('😀 앞\n\n뒤 문장', '앞 뒤')
    expect(p.hit).toBe('앞\n\n뒤')
    expect(p.before).toBe('😀 ')
  })
})
