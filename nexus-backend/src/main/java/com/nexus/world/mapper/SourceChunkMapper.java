package com.nexus.world.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.nexus.world.entity.SourceChunk;
import org.apache.ibatis.annotations.Mapper;

/**
 * 原文分片 Mapper，供 ingestion 抽取流水线写入与 ask 问答检索共用。
 * 所有查询/删除必须带 user_id 条件（隔离红线）。
 */
@Mapper
public interface SourceChunkMapper extends BaseMapper<SourceChunk> {
}
