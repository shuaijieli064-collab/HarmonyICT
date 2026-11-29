package com.nexus.ingestion.pipeline;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.nexus.ai.dto.OcrRequest;

/**
 * 原文分片器（最终版冲刺 P0-1 Ask NEXUS，A-2）。
 * 为什么按段落切而不按字数硬切：问答检索命中后要把整段回显给用户做引用，段落边界对人是可读的；
 * 超长单段再按上限硬切，保证单片不超过 {@link #MAX_CHUNK_CHARS}，控制 Prompt 体积与 ILIKE 扫描成本。
 * 纯函数、无 Spring 依赖，便于单测。
 */
public final class SourceChunker {

    /** 单片最大字符数（中文约 800 字 ≈ 1200 token 以内） */
    public static final int MAX_CHUNK_CHARS = 800;

    /** 单个来源最多写入的分片数，防止超大文档撑爆表与 Prompt */
    public static final int MAX_CHUNKS_PER_SOURCE = 300;

    /**
     * 空行视为段落边界：已累积内容达到该长度才在空行处落片；
     * 更短的相邻段落继续并入同一片，避免发票行项目之类的大量碎片段耗尽分片上限。
     */
    public static final int PARAGRAPH_BREAK_MIN_CHARS = 120;

    private SourceChunker() {
    }

    /**
     * @param index 分片序号（从 0 起连续）
     * @param page   所属页码；纯文本/无法分页时为 null
     * @param content 分片正文（已去除首尾空白，非空）
     */
    public record Chunk(int index, Integer page, String content) {
    }

    /**
     * 有 OCR/解析分页块时按页聚合后切段（page 回填页码）；否则把全文当作单一流按换行切段。
     */
    public static List<Chunk> chunk(String fullText, List<OcrRequest.OcrResult.TextBlock> blocks) {
        List<Chunk> chunks = new ArrayList<>();
        if (blocks != null && !blocks.isEmpty()) {
            // 同页多个块按出现顺序拼接；页码按升序整理
            Map<Integer, StringBuilder> pages = new LinkedHashMap<>();
            List<Integer> pageOrder = new ArrayList<>();
            for (OcrRequest.OcrResult.TextBlock block : blocks) {
                if (block == null || block.text() == null || block.text().isBlank()) {
                    continue;
                }
                int page = block.page() > 0 ? block.page() : 0;
                StringBuilder sb = pages.get(page);
                if (sb == null) {
                    sb = new StringBuilder();
                    pages.put(page, sb);
                    pageOrder.add(page);
                }
                sb.append(block.text().strip()).append('\n');
            }
            pageOrder.sort(null);
            for (Integer page : pageOrder) {
                pack(pages.get(page).toString(), page == 0 ? null : page, chunks);
            }
            return chunks;
        }
        if (fullText != null && !fullText.isBlank()) {
            pack(fullText, null, chunks);
        }
        return chunks;
    }

    /** 按换行聚合段落：空行在内容足够长时落片；超限即落片；超长单行硬切 */
    private static void pack(String text, Integer page, List<Chunk> out) {
        StringBuilder buffer = new StringBuilder();
        for (String line : text.split("\\r?\\n", -1)) {
            String stripped = line.strip();
            if (stripped.isEmpty()) {
                if (buffer.length() >= PARAGRAPH_BREAK_MIN_CHARS) {
                    flush(buffer, page, out);
                }
                continue;
            }
            if (stripped.length() > MAX_CHUNK_CHARS) {
                flush(buffer, page, out);
                for (int start = 0; start < stripped.length(); start += MAX_CHUNK_CHARS) {
                    int end = Math.min(stripped.length(), start + MAX_CHUNK_CHARS);
                    add(stripped.substring(start, end).strip(), page, out);
                }
                continue;
            }
            if (buffer.length() + stripped.length() + 1 > MAX_CHUNK_CHARS) {
                flush(buffer, page, out);
            }
            if (buffer.length() > 0) {
                buffer.append('\n');
            }
            buffer.append(stripped);
        }
        flush(buffer, page, out);
    }

    private static void flush(StringBuilder buffer, Integer page, List<Chunk> out) {
        if (buffer.length() == 0) {
            return;
        }
        add(buffer.toString().strip(), page, out);
        buffer.setLength(0);
    }

    private static void add(String content, Integer page, List<Chunk> out) {
        if (content.isEmpty() || out.size() >= MAX_CHUNKS_PER_SOURCE) {
            return;
        }
        out.add(new Chunk(out.size(), page, content));
    }
}
