-- 12-14 增补契约 6.1：抽取人工确认环节（md 导入链路审查问题 #1）
-- 来源状态机扩展：pending → parsing → pending_review → parsed / failed
-- V1 基线中的 chk_source_status 仅含 4 值，此处放宽为 5 值（含 pending_review）
ALTER TABLE world_sources DROP CONSTRAINT IF EXISTS chk_source_status;
ALTER TABLE world_sources ADD CONSTRAINT chk_source_status
    CHECK (status IN ('pending','parsing','parsed','pending_review','failed'));
