import { afterEach, describe, expect, it, vi } from 'vitest'
import { ApiError, buildUrl, request, toApiError } from './client'
import { templatesApi } from './endpoints'

function jsonResponse(status: number, body: unknown, type = 'application/problem+json') {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': type } })
}

afterEach(() => vi.unstubAllGlobals())

describe('toApiError', () => {
  it('Problem Details 의 code·detail·fieldErrors 를 읽는다', async () => {
    const err = await toApiError(
      jsonResponse(400, {
        type: 'about:blank', title: 'Bad Request', status: 400, detail: '요청 값이 올바르지 않습니다.',
        code: 'VALIDATION_FAILED',
        details: { fieldErrors: [{ field: 'count', reason: '1~20 사이여야 합니다.' }] },
      }),
    )
    expect(err).toBeInstanceOf(ApiError)
    expect(err.status).toBe(400)
    expect(err.code).toBe('VALIDATION_FAILED')
    expect(err.detail).toBe('요청 값이 올바르지 않습니다.')
    expect(err.fieldErrors).toEqual([{ field: 'count', reason: '1~20 사이여야 합니다.' }])
  })

  it('details 의 다른 값도 보존한다', async () => {
    const err = await toApiError(
      jsonResponse(409, { status: 409, detail: '이미 있는 자료', code: 'DUPLICATE_DOCUMENT', details: { existingDocumentId: 12 } }),
    )
    expect(err.details.existingDocumentId).toBe(12)
    expect(err.fieldErrors).toEqual([])
  })

  it('JSON 이 아닌 프록시 오류는 연결 오류로 만든다', async () => {
    const err = await toApiError(new Response('<html>Bad Gateway</html>', { status: 502 }))
    expect(err.code).toBe('HTTP_502')
    expect(err.detail).toContain('서버에 연결할 수 없습니다')
  })

  it('code 없는 JSON 은 HTTP_상태로 만든다', async () => {
    const err = await toApiError(jsonResponse(418, { message: 'x' }, 'application/json'))
    expect(err.code).toBe('HTTP_418')
  })
})

describe('request', () => {
  it('fetch 자체가 실패하면 NETWORK_ERROR', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('failed to fetch')))
    await expect(request('GET', '/api/x')).rejects.toMatchObject({ code: 'NETWORK_ERROR', status: 0 })
  })

  it('실패 응답은 ApiError 로 던진다', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse(404, { detail: '자료 없음', code: 'DOCUMENT_NOT_FOUND', details: {} })))
    await expect(request('GET', '/api/documents/9')).rejects.toMatchObject({ code: 'DOCUMENT_NOT_FOUND', status: 404 })
  })

  it('204 는 undefined, JSON 본문은 파싱, POST 는 JSON 으로 보낸다', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response(null, { status: 204 }))
      .mockResolvedValueOnce(jsonResponse(201, { id: 1 }, 'application/json'))
    vi.stubGlobal('fetch', fetchMock)
    expect(await request('DELETE', '/api/documents/1')).toBeUndefined()
    expect(await request('POST', '/api/summaries', { body: { documentIds: [1] } })).toEqual({ id: 1 })
    const init = fetchMock.mock.calls[1][1] as RequestInit
    expect((init.headers as Record<string, string>)['Content-Type']).toBe('application/json')
    expect(init.body).toBe('{"documentIds":[1]}')
  })

  it('모든 요청에 X-Study-Buddy 헤더를 단다 (서버의 CSRF 검사)', async () => {
    const fetchMock = vi.fn().mockResolvedValue(new Response(null, { status: 204 }))
    vi.stubGlobal('fetch', fetchMock)
    await request('DELETE', '/api/documents/1')
    await request('POST', '/api/documents', { form: new FormData() })
    await request('GET', '/api/documents')
    for (const call of fetchMock.mock.calls) {
      expect(((call[1] as RequestInit).headers as Record<string, string>)['X-Study-Buddy']).toBe('1')
    }
  })

  it('양식 수정은 같은 ID 로 PUT 한다 (삭제 후 재등록 아님)', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(
      jsonResponse(200, { id: 3, kind: 'SUMMARY', name: 'n', content: '{{sections}}', createdAt: 'x' }, 'application/json'),
    )
    vi.stubGlobal('fetch', fetchMock)
    const t = await templatesApi.update(3, { kind: 'SUMMARY', name: 'n', content: '{{sections}}' })
    expect(t.id).toBe(3)
    expect(fetchMock).toHaveBeenCalledTimes(1)
    const [url, init] = fetchMock.mock.calls[0] as [string, RequestInit]
    expect(url).toBe('/api/templates/3')
    expect(init.method).toBe('PUT')
    expect(init.body).toBe('{"kind":"SUMMARY","name":"n","content":"{{sections}}"}')
  })
})

describe('buildUrl', () => {
  it('빈 값은 빼고 배열은 쉼표로 잇는다', () => {
    expect(buildUrl('/api/search', { q: '교착 상태', documentIds: [1, 2], topK: undefined, kind: '' }))
      .toBe('/api/search?q=%EA%B5%90%EC%B0%A9+%EC%83%81%ED%83%9C&documentIds=1%2C2')
  })
})
