-- study-buddy 초기 스키마 (명세 4장)
CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE document (
    id                BIGSERIAL PRIMARY KEY,
    owner_id          VARCHAR(64)  NOT NULL DEFAULT 'local',
    title             VARCHAR(200) NOT NULL,
    original_filename VARCHAR(255) NOT NULL,
    media_type        VARCHAR(50)  NOT NULL CHECK (media_type IN ('application/pdf', 'text/markdown', 'text/plain')),
    size_bytes        BIGINT       NOT NULL CHECK (size_bytes > 0),
    content_hash      CHAR(64)     NOT NULL,
    status            VARCHAR(20)  NOT NULL CHECK (status IN ('UPLOADED', 'PROCESSING', 'READY', 'FAILED')),
    failure_code      VARCHAR(50),
    page_count        INT,
    chunk_count       INT,
    created_at        TIMESTAMPTZ  NOT NULL,
    updated_at        TIMESTAMPTZ  NOT NULL,
    CONSTRAINT uq_document_owner_hash UNIQUE (owner_id, content_hash)
);
CREATE INDEX ix_document_owner_created ON document (owner_id, created_at DESC);

-- section_seq / section_title / section_path 는 명세 표에 없는 보조 컬럼이다.
-- 원본 파일을 보관하지 않으므로(Q6) 요약 섹션(R18, PDF 북마크 포함)을 등록 시점에 계산해 둔다.
CREATE TABLE document_chunk (
    id            BIGSERIAL PRIMARY KEY,
    document_id   BIGINT        NOT NULL REFERENCES document (id) ON DELETE CASCADE,
    seq           INT           NOT NULL CHECK (seq >= 0),
    page          INT           CHECK (page >= 1),
    heading_path  VARCHAR(1000),
    content       TEXT          NOT NULL,
    char_count    INT           NOT NULL,
    embedding     VECTOR(384)   NOT NULL,
    section_seq   INT           NOT NULL,
    section_title VARCHAR(1000) NOT NULL,
    section_path  VARCHAR(1000),
    created_at    TIMESTAMPTZ   NOT NULL,
    CONSTRAINT uq_chunk_document_seq UNIQUE (document_id, seq)
);
CREATE INDEX ix_chunk_embedding ON document_chunk USING hnsw (embedding vector_cosine_ops);

CREATE TABLE template (
    id         BIGSERIAL PRIMARY KEY,
    owner_id   VARCHAR(64)  NOT NULL DEFAULT 'local',
    kind       VARCHAR(20)  NOT NULL CHECK (kind IN ('SUMMARY', 'CHEATSHEET')),
    name       VARCHAR(100) NOT NULL,
    content    TEXT         NOT NULL,
    created_at TIMESTAMPTZ  NOT NULL,
    CONSTRAINT uq_template_owner_kind_name UNIQUE (owner_id, kind, name)
);

CREATE TABLE generation (
    id                BIGSERIAL PRIMARY KEY,
    owner_id          VARCHAR(64)  NOT NULL DEFAULT 'local',
    kind              VARCHAR(20)  NOT NULL CHECK (kind IN ('SUMMARY', 'CHEATSHEET')),
    mode              VARCHAR(20),
    template_id       BIGINT REFERENCES template (id) ON DELETE SET NULL,
    content_json      JSONB        NOT NULL,
    rendered_markdown TEXT         NOT NULL,
    model_mode        VARCHAR(10)  NOT NULL CHECK (model_mode IN ('REAL', 'FAKE')),
    model_name        VARCHAR(100),
    dropped_count     INT          NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ  NOT NULL,
    CONSTRAINT ck_generation_mode CHECK (
        (kind = 'SUMMARY' AND mode IN ('ONE_PAGE', 'DETAILED'))
        OR (kind = 'CHEATSHEET' AND mode IS NULL))
);
CREATE INDEX ix_generation_owner_kind_created ON generation (owner_id, kind, created_at DESC);

CREATE TABLE generation_document (
    generation_id BIGINT NOT NULL REFERENCES generation (id) ON DELETE CASCADE,
    document_id   BIGINT NOT NULL,
    position      INT    NOT NULL,
    PRIMARY KEY (generation_id, document_id)
);
CREATE INDEX ix_generation_document_document ON generation_document (document_id);

CREATE TABLE quiz (
    id              BIGSERIAL PRIMARY KEY,
    owner_id        VARCHAR(64)   NOT NULL DEFAULT 'local',
    difficulty      VARCHAR(10)   NOT NULL CHECK (difficulty IN ('EASY', 'NORMAL', 'HARD')),
    types           VARCHAR(20)[] NOT NULL,
    topic           VARCHAR(200),
    requested_count INT           NOT NULL CHECK (requested_count BETWEEN 1 AND 20),
    created_count   INT           NOT NULL CHECK (created_count >= 1),
    discarded_count INT           NOT NULL,
    discard_reasons JSONB         NOT NULL,
    model_mode      VARCHAR(10)   NOT NULL CHECK (model_mode IN ('REAL', 'FAKE')),
    model_name      VARCHAR(100),
    created_at      TIMESTAMPTZ   NOT NULL
);
CREATE INDEX ix_quiz_owner_created ON quiz (owner_id, created_at DESC);

CREATE TABLE quiz_document (
    quiz_id     BIGINT NOT NULL REFERENCES quiz (id) ON DELETE CASCADE,
    document_id BIGINT NOT NULL,
    position    INT    NOT NULL,
    PRIMARY KEY (quiz_id, document_id)
);
CREATE INDEX ix_quiz_document_document ON quiz_document (document_id);

CREATE TABLE question (
    id              BIGSERIAL PRIMARY KEY,
    quiz_id         BIGINT      NOT NULL REFERENCES quiz (id) ON DELETE CASCADE,
    seq             INT         NOT NULL CHECK (seq >= 1),
    type            VARCHAR(20) NOT NULL CHECK (type IN ('MULTIPLE_CHOICE', 'SHORT_ANSWER', 'ESSAY')),
    difficulty      VARCHAR(10) NOT NULL,
    stem            TEXT        NOT NULL,
    stem_normalized TEXT        NOT NULL,
    options         JSONB,
    answer          JSONB       NOT NULL,
    rubric          JSONB,
    explanation     TEXT        NOT NULL,
    citations       JSONB       NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_question_quiz_seq UNIQUE (quiz_id, seq),
    CONSTRAINT uq_question_quiz_stem UNIQUE (quiz_id, stem_normalized),
    CONSTRAINT ck_question_options CHECK ((type = 'MULTIPLE_CHOICE') = (options IS NOT NULL)),
    CONSTRAINT ck_question_rubric CHECK ((type = 'ESSAY') = (rubric IS NOT NULL)),
    CONSTRAINT ck_question_citations CHECK (jsonb_typeof(citations) = 'array' AND jsonb_array_length(citations) >= 1)
);

CREATE TABLE attempt (
    id          BIGSERIAL PRIMARY KEY,
    question_id BIGINT      NOT NULL REFERENCES question (id) ON DELETE CASCADE,
    answer      JSONB       NOT NULL,
    correct     BOOLEAN     NOT NULL,
    score       INT         NOT NULL,
    max_score   INT         NOT NULL,
    graded_by   VARCHAR(10) NOT NULL CHECK (graded_by IN ('RULE', 'MODEL', 'FAKE')),
    criteria    JSONB,
    is_review   BOOLEAN     NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL
);
CREATE INDEX ix_attempt_question_created ON attempt (question_id, created_at DESC);

CREATE TABLE review_item (
    id              BIGSERIAL PRIMARY KEY,
    owner_id        VARCHAR(64) NOT NULL DEFAULT 'local',
    question_id     BIGINT      NOT NULL UNIQUE REFERENCES question (id) ON DELETE CASCADE,
    box             SMALLINT    NOT NULL CHECK (box BETWEEN 1 AND 5),
    status          VARCHAR(10) NOT NULL CHECK (status IN ('ACTIVE', 'MASTERED')),
    due_date        DATE,
    wrong_count     INT         NOT NULL CHECK (wrong_count >= 1),
    last_attempt_at TIMESTAMPTZ NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL,
    updated_at      TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_review_due CHECK ((status = 'ACTIVE' AND due_date IS NOT NULL) OR (status = 'MASTERED' AND due_date IS NULL))
);
CREATE INDEX ix_review_owner_status_due ON review_item (owner_id, status, due_date, box, id);
