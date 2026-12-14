-- NEXUS 阶段一 · PostgreSQL 初始化 SQL（供 docker 本地联调与云上 RDS 执行）
-- 权威定义见 docs/database-design.md 第 4 节，二者同步维护
CREATE TABLE IF NOT EXISTS users (
    id            BIGINT PRIMARY KEY,
    username      VARCHAR(32)  NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    nickname      VARCHAR(32),
    email         VARCHAR(128),
    status        SMALLINT     NOT NULL DEFAULT 1,
    created_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_users_username UNIQUE (username)
);

CREATE TABLE IF NOT EXISTS world_entities (
    id          BIGINT PRIMARY KEY,
    user_id     BIGINT       NOT NULL REFERENCES users(id),
    entity_type VARCHAR(32)  NOT NULL,
    name        VARCHAR(128) NOT NULL,
    attributes  TEXT         NOT NULL DEFAULT '{}',
    status      SMALLINT     NOT NULL DEFAULT 1,
    created_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_entity_type CHECK (entity_type IN ('person','asset','event','document','org'))
);
CREATE INDEX IF NOT EXISTS idx_we_user_type ON world_entities (user_id, entity_type);
CREATE INDEX IF NOT EXISTS idx_we_user_name ON world_entities (user_id, name);

CREATE TABLE IF NOT EXISTS world_sources (
    id          BIGINT PRIMARY KEY,
    user_id     BIGINT       NOT NULL REFERENCES users(id),
    source_type VARCHAR(16)  NOT NULL,
    file_name   VARCHAR(255),
    obs_key     VARCHAR(512),
    mime_type   VARCHAR(128),
    file_size   BIGINT,
    sha256      CHAR(64),                                -- 文件指纹（SHA-256，去重用）
    page_count  INT,                                     -- 文档页数（OCR/解析回填）
    uploaded_at TIMESTAMP,                               -- 原始上传时间
    status      VARCHAR(16)  NOT NULL DEFAULT 'pending',
    fail_reason VARCHAR(512),                            -- P2-13：抽取失败原因（前端可见，成功/进行中为 NULL）
    created_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_source_type CHECK (source_type IN ('upload','ocr','manual')),
    CONSTRAINT chk_source_status CHECK (status IN ('pending','parsing','parsed','pending_review','failed'))
);
CREATE INDEX IF NOT EXISTS idx_ws_user_status ON world_sources (user_id, status);
CREATE INDEX IF NOT EXISTS idx_ws_user_sha256 ON world_sources (user_id, sha256);

-- 原文分片表（最终版冲刺 P0-1 Ask NEXUS）：上传抽取时按段落切分写入，供问答检索引用原文；
-- (source_id, chunk_index) 唯一，重抽先删后插保证幂等
CREATE TABLE IF NOT EXISTS source_chunks (
    id          BIGINT PRIMARY KEY,
    source_id   BIGINT       NOT NULL REFERENCES world_sources(id),
    user_id     BIGINT       NOT NULL REFERENCES users(id),
    chunk_index INT          NOT NULL,
    page        INT,                                     -- 所属页码（OCR 可得分页时回填，可为空）
    content     TEXT         NOT NULL,
    created_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_source_chunk UNIQUE (source_id, chunk_index)
);
CREATE INDEX IF NOT EXISTS idx_sc_user_source ON source_chunks (user_id, source_id);

CREATE TABLE IF NOT EXISTS world_facts (
    id           BIGINT PRIMARY KEY,
    user_id      BIGINT       NOT NULL REFERENCES users(id),
    subject_id   BIGINT       NOT NULL REFERENCES world_entities(id),
    predicate    VARCHAR(64)  NOT NULL,
    object_value TEXT         NOT NULL,
    value_type   VARCHAR(16)  NOT NULL DEFAULT 'string', -- 宾值类型：string/number/date/boolean
    unit         VARCHAR(16),                             -- 单位（如 元/万元/%）
    normalized_value TEXT,                               -- 归一化宾值（如金额数字化）
    evidence     TEXT,                                   -- 证据原文摘录（可追溯）
    source_id    BIGINT       REFERENCES world_sources(id),
    confidence   NUMERIC(4,3) NOT NULL DEFAULT 0.500,
    valid_from   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    valid_until  TIMESTAMP,
    status       VARCHAR(16)  NOT NULL DEFAULT 'active',
    fact_status  VARCHAR(16)  NOT NULL DEFAULT 'confirmed', -- 抽取侧事实状态：confirmed/inferred/unverified（B 已确认）
    created_at   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_fact_status CHECK (status IN ('active','superseded','retracted')),
    -- 命名为 _enum 后缀：chk_fact_status 已被 status 列约束占用（B review 反馈）
    CONSTRAINT chk_fact_status_enum CHECK (fact_status IN ('confirmed','inferred','unverified')),
    CONSTRAINT chk_fact_confidence CHECK (confidence >= 0 AND confidence <= 1)
);
CREATE INDEX IF NOT EXISTS idx_wf_user_subject_pred ON world_facts (user_id, subject_id, predicate);
CREATE INDEX IF NOT EXISTS idx_wf_user_source ON world_facts (user_id, source_id);
-- P1-5 拍板（联调 2026-11-22）：同源同主体同谓词视为同一事实版本，唯一索引挡重抽重复；
-- source_id 为 NULL 的人工录入不参与唯一约束（标准 NULL 语义），重抽写入走服务层链式失效（upsert）
CREATE UNIQUE INDEX IF NOT EXISTS uk_wf_src_fact ON world_facts (user_id, source_id, subject_id, predicate);

CREATE TABLE IF NOT EXISTS world_events (
    id          BIGINT PRIMARY KEY,
    user_id     BIGINT        NOT NULL REFERENCES users(id),
    entity_id   BIGINT        REFERENCES world_entities(id),
    event_type  VARCHAR(32)   NOT NULL,
    title       VARCHAR(255)  NOT NULL,
    description TEXT,
    occurred_at TIMESTAMP,
    source_id   BIGINT        REFERENCES world_sources(id),
    created_at  TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_event_type CHECK (event_type IN ('education','career','asset','health','contract','other'))
);
CREATE INDEX IF NOT EXISTS idx_wv_user_time ON world_events (user_id, occurred_at);
CREATE INDEX IF NOT EXISTS idx_wv_user_entity ON world_events (user_id, entity_id);

CREATE TABLE IF NOT EXISTS world_risks (
    id          BIGINT PRIMARY KEY,
    user_id     BIGINT        NOT NULL REFERENCES users(id),
    risk_type   VARCHAR(32)   NOT NULL,
    level       VARCHAR(8)    NOT NULL,
    title       VARCHAR(255)  NOT NULL,
    description TEXT,
    entity_id   BIGINT        REFERENCES world_entities(id),
    rule_code   VARCHAR(64)   NOT NULL,
    status      VARCHAR(16)   NOT NULL DEFAULT 'open',
    created_at  TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_risk_level CHECK (level IN ('low','medium','high')),
    CONSTRAINT chk_risk_status CHECK (status IN ('open','acknowledged','resolved'))
);
CREATE INDEX IF NOT EXISTS idx_wr_user_status_level ON world_risks (user_id, status, level);

-- P2-8：风险产生幂等唯一索引（部分索引，与两处 createIfAbsent 查重键精确对应）；
-- resolved 的风险允许同键再生，故谓词排除 resolved
CREATE UNIQUE INDEX IF NOT EXISTS ux_risk_user_rule_entity ON world_risks (user_id, rule_code, entity_id)
    WHERE entity_id IS NOT NULL AND status <> 'resolved';
CREATE UNIQUE INDEX IF NOT EXISTS ux_risk_user_rule_title ON world_risks (user_id, rule_code, title)
    WHERE entity_id IS NULL AND status <> 'resolved';

-- P1-6 拍板（联调 2026-11-22）：风险-证据事实关联表，一条风险可对应多条证据事实；
-- 不用数组列：违反范式、无法反查"某事实影响了哪些风险"、无法加外键
CREATE TABLE IF NOT EXISTS world_risk_facts (
    risk_id BIGINT NOT NULL REFERENCES world_risks(id),
    fact_id BIGINT NOT NULL REFERENCES world_facts(id),
    PRIMARY KEY (risk_id, fact_id)
);
CREATE INDEX IF NOT EXISTS idx_wrf_fact ON world_risk_facts (fact_id);

CREATE TABLE IF NOT EXISTS tasks (
    id          BIGINT PRIMARY KEY,
    user_id     BIGINT        NOT NULL REFERENCES users(id),
    title       VARCHAR(255)  NOT NULL,
    description TEXT,
    status      VARCHAR(16)   NOT NULL DEFAULT 'todo',
    priority    SMALLINT      NOT NULL DEFAULT 0,
    due_date    DATE,
    source_type VARCHAR(16)   NOT NULL DEFAULT 'manual',
    risk_id     BIGINT        REFERENCES world_risks(id),
    related_fact_id BIGINT    REFERENCES world_facts(id),
    created_at  TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_task_status CHECK (status IN ('todo','in_progress','done','cancelled')),
    CONSTRAINT chk_task_priority CHECK (priority IN (0,1,2)),
    CONSTRAINT chk_task_source CHECK (source_type IN ('manual','risk','agent'))
);
CREATE INDEX IF NOT EXISTS idx_tk_user_status ON tasks (user_id, status);
CREATE INDEX IF NOT EXISTS idx_tk_user_due ON tasks (user_id, due_date);

CREATE TABLE IF NOT EXISTS agent_runs (
    id           BIGINT PRIMARY KEY,
    user_id      BIGINT        NOT NULL REFERENCES users(id),
    trigger_type VARCHAR(16)   NOT NULL,
    intent       VARCHAR(255)  NOT NULL,
    status       VARCHAR(16)   NOT NULL DEFAULT 'running',
    summary      TEXT,
    started_at   TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    finished_at  TIMESTAMP,
    created_at   TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at   TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_run_trigger CHECK (trigger_type IN ('manual','scheduled','event')),
    CONSTRAINT chk_run_status CHECK (status IN ('running','succeeded','failed','cancelled'))
);
CREATE INDEX IF NOT EXISTS idx_ar_user_status ON agent_runs (user_id, status);

CREATE TABLE IF NOT EXISTS agent_action_logs (
    id          BIGINT PRIMARY KEY,
    user_id     BIGINT        NOT NULL REFERENCES users(id),
    run_id      BIGINT        NOT NULL REFERENCES agent_runs(id),
    action_type VARCHAR(64)   NOT NULL,
    level       VARCHAR(4)    NOT NULL,
    target_type VARCHAR(32),
    target_id   BIGINT,
    payload     TEXT          NOT NULL DEFAULT '{}',
    result      VARCHAR(16)   NOT NULL DEFAULT 'pending',
    authorized  BOOLEAN       NOT NULL DEFAULT FALSE,
    created_at  TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_log_level CHECK (level IN ('L0','L1','L2')),
    CONSTRAINT chk_log_result CHECK (result IN ('pending','executing','success','failure','denied','reverted'))
);
CREATE INDEX IF NOT EXISTS idx_wal_user_run ON agent_action_logs (user_id, run_id);
CREATE INDEX IF NOT EXISTS idx_wal_user_level ON agent_action_logs (user_id, level);
-- 通知表（体量扩充新增）：站内提醒（风险产生 / Agent 动作结果 / 系统公告）；
-- ref_type + ref_id 指向来源记录，同步逻辑按 (ref_type, ref_id) 幂等
CREATE TABLE IF NOT EXISTS notifications (
    id          BIGINT PRIMARY KEY,
    user_id     BIGINT        NOT NULL REFERENCES users(id),
    category    VARCHAR(16)   NOT NULL,
    title       VARCHAR(255)  NOT NULL,
    content     TEXT,
    ref_type    VARCHAR(32),
    ref_id      BIGINT,
    read_at     TIMESTAMP,
    created_at  TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_notification_category CHECK (category IN ('risk','agent','system'))
);
CREATE INDEX IF NOT EXISTS idx_nt_user_read ON notifications (user_id, read_at);
CREATE INDEX IF NOT EXISTS idx_nt_user_created ON notifications (user_id, created_at);
CREATE INDEX IF NOT EXISTS idx_nt_ref ON notifications (ref_type, ref_id);

-- 风险趋势快照表（扩展 B 组）：每日记录 open 风险等级分布，(user_id, snapshot_date) 唯一
CREATE TABLE IF NOT EXISTS risk_snapshots (
    id            BIGINT PRIMARY KEY,
    user_id       BIGINT       NOT NULL REFERENCES users(id),
    snapshot_date DATE         NOT NULL,
    open_count    INT          NOT NULL DEFAULT 0,
    high_count    INT          NOT NULL DEFAULT 0,
    medium_count  INT          NOT NULL DEFAULT 0,
    low_count     INT          NOT NULL DEFAULT 0,
    created_at    TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_risk_snapshot UNIQUE (user_id, snapshot_date)
);
CREATE INDEX IF NOT EXISTS idx_rs_user_date ON risk_snapshots (user_id, snapshot_date);
-- 风险规则配置表（最终版冲刺 P1-2 规则资产化）：规则开关与阈值外置，改配置不发版；
-- rule_key 为规则族键，threshold_days 为天数型规则窗口上限，缺行时代码按默认值兜底
CREATE TABLE IF NOT EXISTS risk_rule_config (
    id              BIGINT PRIMARY KEY,
    rule_key        VARCHAR(64)   NOT NULL UNIQUE,
    enabled         BOOLEAN       NOT NULL DEFAULT TRUE,
    threshold_days  INT,
    params_json     TEXT,
    description     VARCHAR(255),
    advice_template TEXT,
    updated_at      TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP
);
INSERT INTO risk_rule_config (id, rule_key, enabled, threshold_days, description) VALUES
    (1,  'CERT_EXPIRY',                TRUE, 30,  '证书到期提醒：certificate 类事实 valid_until 窗口内到期'),
    (2,  'DATA_STALENESS',             TRUE, 180, '数据陈旧提醒：active 事实超过窗口天数未更新'),
    (3,  'WARRANTY_EXPIRY',            TRUE, 30,  '保修到期：warranty_until 三档预警（1D/7D/窗口上限）'),
    (4,  'SUBSCRIPTION_EXPIRY',        TRUE, 30,  '订阅到期：subscription_renewal_at/end_at 三档预警'),
    (5,  'DEADLINE',                   TRUE, 30,  '期限监控：任务/目标/项目截止三档预警'),
    (6,  'BUDGET_WARNING',             TRUE, NULL, '预算临近：折算月支出达到预算 80%'),
    (7,  'BUDGET_OVERSPENT',           TRUE, NULL, '预算超支：折算月支出超过预算上限'),
    (8,  'DUPLICATE_SUBSCRIPTION',     TRUE, NULL, '重复订阅：同名主体多份 subscription_price'),
    (9,  'SCHEDULE_CONFLICT',          TRUE, NULL, '日程冲突：同日或同时段多个事件'),
    (10, 'SUBSCRIPTION_PRICE_CONFLICT', TRUE, NULL, '订阅价格冲突：同一主体多个不同 subscription_price')
ON CONFLICT (rule_key) DO NOTHING;
