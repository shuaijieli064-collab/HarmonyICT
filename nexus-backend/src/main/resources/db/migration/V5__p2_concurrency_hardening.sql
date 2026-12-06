-- P2 并发加固迁移（2026-12-06，任务包 P2 批次 + C4 拍板）
-- 1) P2-13：抽取失败原因落库
ALTER TABLE world_sources ADD COLUMN IF NOT EXISTS fail_reason VARCHAR(512);

-- 2) P2-8：风险产生幂等唯一索引（部分索引，与 RiskRuleEngine / RiskAnalysisPipelineService
--    两处 createIfAbsent 查重键精确对应）；resolved 的风险允许同键再生，谓词排除 resolved
CREATE UNIQUE INDEX IF NOT EXISTS ux_risk_user_rule_entity ON world_risks (user_id, rule_code, entity_id)
    WHERE entity_id IS NOT NULL AND status <> 'resolved';
CREATE UNIQUE INDEX IF NOT EXISTS ux_risk_user_rule_title ON world_risks (user_id, rule_code, title)
    WHERE entity_id IS NULL AND status <> 'resolved';

-- 3) C4 拍板：tasks.source_type CHECK 收紧为 3 值（API 层不开放 extracted）
--    NOT VALID：不校验已有行（历史 extracted 数据保留可查），仅约束新写入
ALTER TABLE tasks DROP CONSTRAINT IF EXISTS chk_task_source;
ALTER TABLE tasks ADD CONSTRAINT chk_task_source CHECK (source_type IN ('manual','risk','agent')) NOT VALID;