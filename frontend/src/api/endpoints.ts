import { api } from './client'
import type {
  Answer, AttemptResponse, CheatsheetResponse, ChunkResponse, DocumentResponse, DueResponse, Page, QuizCreateRequest,
  QuizResponse, ReviewItem, SummaryMode, SummaryResponse, SystemStatus, TemplateKind, TemplateRequest, TemplateResponse,
} from './types'

export const systemApi = {
  status: () => api.get<SystemStatus>('/api/system/status'),
}

export const documentsApi = {
  list: (page = 0, size = 20, status?: string) => api.get<Page<DocumentResponse>>('/api/documents', { page, size, status }),
  get: (id: number) => api.get<DocumentResponse>(`/api/documents/${id}`),
  remove: (id: number) => api.del(`/api/documents/${id}`),
  chunks: (id: number, page = 0, size = 20) => api.get<Page<ChunkResponse>>(`/api/documents/${id}/chunks`, { page, size }),
  chunk: (chunkId: number) => api.get<ChunkResponse>(`/api/chunks/${chunkId}`),
  upload: (file: File, title?: string) => {
    const form = new FormData()
    form.append('file', file)
    if (title && title.trim()) form.append('title', title.trim())
    return api.upload<DocumentResponse>('/api/documents', form)
  },
}

export const templatesApi = {
  list: (kind?: TemplateKind, page = 0, size = 100) => api.get<Page<TemplateResponse>>('/api/templates', { kind, page, size }),
  get: (id: number) => api.get<TemplateResponse>(`/api/templates/${id}`),
  create: (req: TemplateRequest) => api.post<TemplateResponse>('/api/templates', req),
  update: (id: number, req: TemplateRequest) => api.put<TemplateResponse>(`/api/templates/${id}`, req),
  remove: (id: number) => api.del(`/api/templates/${id}`),
}

export const summariesApi = {
  create: (documentIds: number[], mode: SummaryMode, templateId: number | null) =>
    api.post<SummaryResponse>('/api/summaries', { documentIds, mode, templateId }),
  list: (page = 0, size = 20) => api.get<Page<SummaryResponse>>('/api/summaries', { page, size }),
  get: (id: number) => api.get<SummaryResponse>(`/api/summaries/${id}`),
  remove: (id: number) => api.del(`/api/summaries/${id}`),
}

export const cheatsheetsApi = {
  create: (documentIds: number[], templateId: number | null) =>
    api.post<CheatsheetResponse>('/api/cheatsheets', { documentIds, templateId }),
  list: (page = 0, size = 20) => api.get<Page<CheatsheetResponse>>('/api/cheatsheets', { page, size }),
  get: (id: number) => api.get<CheatsheetResponse>(`/api/cheatsheets/${id}`),
  remove: (id: number) => api.del(`/api/cheatsheets/${id}`),
}

export const quizzesApi = {
  create: (req: QuizCreateRequest) => api.post<QuizResponse>('/api/quizzes', req),
  list: (page = 0, size = 20) => api.get<Page<QuizResponse>>('/api/quizzes', { page, size }),
  get: (id: number) => api.get<QuizResponse>(`/api/quizzes/${id}`),
  remove: (id: number) => api.del(`/api/quizzes/${id}`),
  submit: (questionId: number, answer: Answer) =>
    api.post<AttemptResponse>(`/api/questions/${questionId}/attempts`, { answer }),
}

export const reviewsApi = {
  due: (limit = 20) => api.get<DueResponse>('/api/reviews/due', { limit }),
  list: (status?: 'ACTIVE' | 'MASTERED', page = 0, size = 50) => api.get<Page<ReviewItem>>('/api/reviews', { status, page, size }),
}
