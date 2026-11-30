package com.nexus.risk.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

/**
 * 风险规则配置实体，对应 risk_rule_config（最终版冲刺 P1-2 规则资产化）。
 * rule_key 为规则族键（如 DEADLINE 族产出 DEADLINE_1D/_7D/_30D 三个 rule_code）；
 * 全局配置（无 user_id 列）；缺行时调用方按代码默认值兜底，保证空表不影响现有行为。
 */
@TableName("risk_rule_config")
public class RiskRuleConfig {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private String ruleKey;

    private Boolean enabled;

    private Integer thresholdDays;

    /** 预留扩展参数（JSON），当前未消费 */
    private String paramsJson;

    private String description;

    /** 处置建议模板（B 侧解释模板消费），当前仅存储 */
    private String adviceTemplate;

    @TableField("updated_at")
    private Instant updatedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getRuleKey() {
        return ruleKey;
    }

    public void setRuleKey(String ruleKey) {
        this.ruleKey = ruleKey;
    }

    public Boolean getEnabled() {
        return enabled;
    }

    public void setEnabled(Boolean enabled) {
        this.enabled = enabled;
    }

    public Integer getThresholdDays() {
        return thresholdDays;
    }

    public void setThresholdDays(Integer thresholdDays) {
        this.thresholdDays = thresholdDays;
    }

    public String getParamsJson() {
        return paramsJson;
    }

    public void setParamsJson(String paramsJson) {
        this.paramsJson = paramsJson;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getAdviceTemplate() {
        return adviceTemplate;
    }

    public void setAdviceTemplate(String adviceTemplate) {
        this.adviceTemplate = adviceTemplate;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}