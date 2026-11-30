package com.nexus.risk.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.nexus.risk.entity.RiskRuleConfig;
import org.apache.ibatis.annotations.Mapper;

/** 风险规则配置 Mapper（P1-2 规则资产化）。必须放 *.mapper 包（@MapperScan 只扫该层，见 HANDOVER 踩坑记录）。 */
@Mapper
public interface RiskRuleConfigMapper extends BaseMapper<RiskRuleConfig> {
}