-- V3：风险规则配置表增量迁移（最终版冲刺 P1-2 规则资产化）
-- 场景：已按 V1/V2 初始化的库（云上 RDS / 本地 docker）升级时补建 risk_rule_config。
-- 全部 IF NOT EXISTS / ON CONFLICT DO NOTHING，幂等：新库由 V1 建表后本脚本种子空跑，不报错。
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