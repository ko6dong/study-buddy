// 백엔드 DTO 와 같은 모양 (docs/specs/study-buddy.md 3장, backend/src/main/java/app/studybuddy)

export interface Page<T> {
  items: T[]
  page: number
  size: number
  totalElements: number
}

export interface Citation {
  chunkId: number
  documentId: number
  documentTitle: string
  page: number | null
  headingPath: string | null
  quote: string
}

export type DocumentStatus = 'UPLOADED' | 'PROCESSING' | 'READY' | 'FAILED'

export interface DocumentResponse {
  id: number
  title: string
  originalFilename: string
  mediaType: string
  sizeBytes: number
  contentHash: string
  status: DocumentStatus
  failureCode: string | null
  pageCount: number | null
  chunkCount: number | null
  createdAt: string
  updatedAt: string
}

export interface ChunkResponse {
  id: number
  documentId: number
  seq: number
  page: number | null
  headingPath: string | null
  content: string
  charCount: number
}

export type TemplateKind = 'SUMMARY' | 'CHEATSHEET'

export interface TemplateRequest {
  kind: TemplateKind
  name: string
  content: string
}

export interface TemplateResponse extends TemplateRequest {
  id: number
  createdAt: string
}

export type SummaryMode = 'ONE_PAGE' | 'DETAILED'

export interface Statement {
  text: string
  citations: Citation[]
}

export interface SummarySection {
  title: string
  sourceRange: { documentId: number; pageFrom: number | null; pageTo: number | null; headingPath: string | null } | null
  notFoundInSource: boolean
  statements: Statement[]
}

export interface SummaryResponse {
  id: number
  kind: 'SUMMARY'
  mode: SummaryMode
  documentIds: number[]
  templateId: number | null
  modelMode: string
  droppedCount: number
  sections: SummarySection[]
  markdown: string
  createdAt: string
}

export interface Category<T> {
  notFoundInSource: boolean
  items: T[]
}

export interface Definition { term: string; definition: string; citations: Citation[] }
export interface Formula { name: string; formula: string; description: string | null; citations: Citation[] }
export interface Comparison {
  title: string
  concepts: string[]
  rows: { aspect: string; values: string[] }[]
  citations: Citation[]
}
export interface Pitfall { text: string; citations: Citation[] }
export interface ExpectedQuestion { question: string; answerHint: string | null; citations: Citation[] }

export interface CheatsheetResponse {
  id: number
  kind: 'CHEATSHEET'
  documentIds: number[]
  templateId: number | null
  modelMode: string
  droppedCount: number
  definitions: Category<Definition>
  formulas: Category<Formula>
  comparisons: Category<Comparison>
  pitfalls: Category<Pitfall>
  expectedQuestions: Category<ExpectedQuestion>
  markdown: string
  createdAt: string
}

export type QuestionType = 'MULTIPLE_CHOICE' | 'SHORT_ANSWER' | 'ESSAY'
export type Difficulty = 'EASY' | 'NORMAL' | 'HARD'

export interface RubricItem { criterion: string; points: number }

export interface QuestionView {
  id: number
  seq?: number
  type: QuestionType
  difficulty?: Difficulty
  stem: string
  options: string[] | null
  rubric: RubricItem[] | null
}

export interface QuizCreateRequest {
  documentIds: number[]
  types: QuestionType[]
  difficulty: Difficulty
  count: number
  topic?: string | null
}

export interface QuizResponse {
  id: number
  documentIds: number[]
  difficulty: Difficulty
  topic: string | null
  requestedCount: number
  createdCount: number
  discardedCount: number
  discardReasons: Record<string, number>
  modelMode: string
  questions: QuestionView[]
  createdAt: string
}

export type Answer = { selectedIndex: number } | { text: string }

export interface ReviewView {
  reviewItemId: number
  status: 'ACTIVE' | 'MASTERED'
  box: number
  dueDate: string
  wrongCount: number
}

export interface AttemptResponse {
  attemptId: number
  questionId: number
  type: QuestionType
  correct: boolean
  score: number
  maxScore: number
  gradedBy: 'RULE' | 'MODEL' | 'FAKE'
  correctAnswer: {
    selectedIndex: number | null
    text: string | null
    acceptedAnswers: string[] | null
    modelAnswer: string | null
  } | null
  explanation: string | null
  citations: Citation[]
  criteria: { criterion: string; points: number; score: number; feedback: string }[] | null
  review: ReviewView | null
  createdAt: string
}

export interface DueItem {
  reviewItemId: number
  box: number
  dueDate: string
  wrongCount: number
  question: QuestionView
}

export interface DueResponse {
  date: string
  items: DueItem[]
}

export interface ReviewItem extends ReviewView {
  lastAttemptAt: string | null
  question: QuestionView
}

export interface SystemStatus {
  modelMode: 'FAKE' | 'REAL'
  chatModel: string | null
  embeddingModel: string
  embeddingDimensions: number
  maxUploadBytes: number
  zone: string
}
