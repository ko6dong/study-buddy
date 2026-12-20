// fetch 래퍼. 오류는 모두 ApiError 로 바꾼다 (Problem Details: code/detail/details.fieldErrors).

export interface FieldError {
  field: string
  reason: string
}

export class ApiError extends Error {
  readonly status: number
  readonly code: string
  readonly detail: string
  readonly details: Record<string, unknown>
  readonly fieldErrors: FieldError[]

  constructor(status: number, code: string, detail: string, details: Record<string, unknown> = {}) {
    super(`${code}: ${detail}`)
    this.name = 'ApiError'
    this.status = status
    this.code = code
    this.detail = detail
    this.details = details
    this.fieldErrors = toFieldErrors(details.fieldErrors)
  }
}

function toFieldErrors(v: unknown): FieldError[] {
  if (!Array.isArray(v)) return []
  return v
    .filter((e): e is Record<string, unknown> => typeof e === 'object' && e !== null)
    .map((e) => ({ field: String(e.field ?? ''), reason: String(e.reason ?? '') }))
}

function isRecord(v: unknown): v is Record<string, unknown> {
  return typeof v === 'object' && v !== null && !Array.isArray(v)
}

/** 실패 응답을 ApiError 로. Problem Details 가 아니면(프록시 오류 등) HTTP_상태 코드로 만든다. */
export async function toApiError(res: Response): Promise<ApiError> {
  let body: unknown = null
  const text = await res.text().catch(() => '')
  if (text) {
    try {
      body = JSON.parse(text)
    } catch {
      body = null
    }
  }
  if (isRecord(body) && typeof body.code === 'string') {
    const detail = typeof body.detail === 'string' && body.detail ? body.detail : String(body.title ?? res.statusText)
    return new ApiError(res.status, body.code, detail, isRecord(body.details) ? body.details : {})
  }
  if (res.status === 502 || res.status === 503 || res.status === 504) {
    return new ApiError(res.status, `HTTP_${res.status}`, '서버에 연결할 수 없습니다. 백엔드가 실행 중인지 확인하세요.')
  }
  return new ApiError(res.status, `HTTP_${res.status}`, `요청이 실패했습니다 (HTTP ${res.status}).`)
}

export type Query = Record<string, string | number | boolean | number[] | null | undefined>

export function buildUrl(path: string, query?: Query): string {
  if (!query) return path
  const params = new URLSearchParams()
  for (const [k, v] of Object.entries(query)) {
    if (v === null || v === undefined || v === '') continue
    params.set(k, Array.isArray(v) ? v.join(',') : String(v))
  }
  const qs = params.toString()
  return qs ? `${path}?${qs}` : path
}

export async function request<T>(method: string, path: string, opts: { query?: Query; body?: unknown; form?: FormData } = {}): Promise<T> {
  // X-Study-Buddy: 서버가 쓰기 요청에 요구하는 헤더 (다른 사이트의 CSRF 요청을 막기 위함)
  const headers: Record<string, string> = { Accept: 'application/json, application/problem+json', 'X-Study-Buddy': '1' }
  let body: BodyInit | undefined
  if (opts.form) {
    body = opts.form
  } else if (opts.body !== undefined) {
    headers['Content-Type'] = 'application/json'
    body = JSON.stringify(opts.body)
  }
  let res: Response
  try {
    res = await fetch(buildUrl(path, opts.query), { method, headers, body })
  } catch {
    throw new ApiError(0, 'NETWORK_ERROR', '서버에 연결할 수 없습니다. 네트워크와 백엔드 실행 상태를 확인하세요.')
  }
  if (!res.ok) throw await toApiError(res)
  if (res.status === 204) return undefined as T
  const text = await res.text()
  return (text ? JSON.parse(text) : undefined) as T
}

export const api = {
  get: <T>(path: string, query?: Query) => request<T>('GET', path, { query }),
  post: <T>(path: string, body: unknown) => request<T>('POST', path, { body }),
  put: <T>(path: string, body: unknown) => request<T>('PUT', path, { body }),
  del: (path: string) => request<void>('DELETE', path),
  upload: <T>(path: string, form: FormData) => request<T>('POST', path, { form }),
}

/** 오류 표시용: 알 수 없는 예외도 ApiError 로 맞춘다. */
export function asApiError(e: unknown): ApiError {
  if (e instanceof ApiError) return e
  return new ApiError(0, 'CLIENT_ERROR', e instanceof Error ? e.message : String(e))
}
