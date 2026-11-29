package com.nexus.world.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

/**
 * 资料原文分片表，对应 source_chunks（最终版冲刺 P0-1 Ask NEXUS）。
 * 由抽取流水线在文本提取后写入，供问答检索引用原文；分片不可变（重抽整体先删后插），故无 updated_at。
 * 红线：user_id 冗余存储，查询必须带 user_id 过滤。
 */
@TableName("source_chunks")
public class SourceChunk {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    @TableField("source_id")
    private Long sourceId;

    private Long userId;

    /** 分片序号，从 0 起按原文顺序递增；与 source_id 组成唯一键 */
    @TableField("chunk_index")
    private Integer chunkIndex;

    /** 所属页码（OCR 可得分页时回填，纯文本为 null） */
    private Integer page;

    private String content;

    @TableField("created_at")
    private Instant createdAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getSourceId() {
        return sourceId;
    }

    public void setSourceId(Long sourceId) {
        this.sourceId = sourceId;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public Integer getChunkIndex() {
        return chunkIndex;
    }

    public void setChunkIndex(Integer chunkIndex) {
        this.chunkIndex = chunkIndex;
    }

    public Integer getPage() {
        return page;
    }

    public void setPage(Integer page) {
        this.page = page;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
