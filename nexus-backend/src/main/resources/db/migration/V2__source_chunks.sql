-- V2：原文分片表增量迁移（最终版冲刺 P0-1 Ask NEXUS）
-- 场景：已按 V1 初始化的库（云上 RDS / 本地 docker）升级时补建 source_chunks。
-- 全部 IF NOT EXISTS，幂等：新库由 V1 建表后本脚本空跑，不报错。
CREATE TABLE IF NOT EXISTS source_chunks (
    id          BIGINT PRIMARY KEY,
    source_id   BIGINT       NOT NULL REFERENCES world_sources(id),
    user_id     BIGINT       NOT NULL REFERENCES users(id),
    chunk_index INT          NOT NULL,
    page        INT,
    content     TEXT         NOT NULL,
    created_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_source_chunk UNIQUE (source_id, chunk_index)
);
CREATE INDEX IF NOT EXISTS idx_sc_user_source ON source_chunks (user_id, source_id);
