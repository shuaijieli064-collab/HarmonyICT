-- V4：Agent 动作状态机扩展（最终版冲刺 P1-2 Agent 幂等/撤销）
-- 场景：执行器改为"抢占式执行"（pending → executing 原子更新，防并发重复授权产生重复任务），
-- 新增撤销能力（撤销后动作状态 reverted），CHECK 约束同步扩展。
-- 全部 IF EXISTS / IF NOT EXISTS，幂等：新库由 V1 建表（已含新约束）后本脚本空跑，不报错。
ALTER TABLE agent_action_logs DROP CONSTRAINT IF EXISTS chk_log_result;
ALTER TABLE agent_action_logs ADD CONSTRAINT chk_log_result
    CHECK (result IN ('pending','executing','success','failure','denied','reverted'));