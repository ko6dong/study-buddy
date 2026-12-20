export function formatBytes(n: number | null | undefined): string {
  if (n == null) return '-'
  if (n < 1024) return `${n} B`
  if (n < 1024 * 1024) return `${(n / 1024).toFixed(1)} KB`
  return `${(n / 1024 / 1024).toFixed(1)} MB`
}

export function formatDateTime(s: string | null | undefined): string {
  if (!s) return '-'
  const d = new Date(s)
  return Number.isNaN(d.getTime()) ? s : d.toLocaleString('ko-KR')
}

export const STATUS_LABEL: Record<string, string> = {
  UPLOADED: '대기 중',
  PROCESSING: '처리 중',
  READY: '준비됨',
  FAILED: '실패',
}

export const FAILURE_LABEL: Record<string, string> = {
  TEXT_EXTRACTION_FAILED: '텍스트를 뽑지 못했습니다 (암호화·손상 PDF 등)',
  EMPTY_DOCUMENT: '글자가 없는 자료입니다 (스캔 PDF 등)',
  EMBEDDING_FAILED: '임베딩에 실패했습니다',
  DOCUMENT_TOO_LARGE: '자료가 너무 큽니다 (페이지·글자 수 한도 초과)',
  PROCESSING_TIMEOUT: '처리 시간이 너무 오래 걸려 멈췄습니다',
}

export const TYPE_LABEL: Record<string, string> = {
  MULTIPLE_CHOICE: '객관식',
  SHORT_ANSWER: '단답형',
  ESSAY: '서술형',
}

export const DIFFICULTY_LABEL: Record<string, string> = { EASY: '쉬움', NORMAL: '보통', HARD: '어려움' }

export const GRADED_BY_LABEL: Record<string, string> = { RULE: '규칙 채점', MODEL: '모델 채점', FAKE: 'FAKE 채점' }

export const DISCARD_LABEL: Record<string, string> = {
  STRUCTURE: '형식 오류',
  CITATION: '근거 불일치',
  NOT_SUPPORTED: '자료로 뒷받침 안 됨',
  DUPLICATE: '중복',
}

export function citationLocation(c: { page: number | null; headingPath: string | null }): string {
  if (c.page != null) return `p.${c.page}`
  if (c.headingPath) return c.headingPath
  return ''
}
