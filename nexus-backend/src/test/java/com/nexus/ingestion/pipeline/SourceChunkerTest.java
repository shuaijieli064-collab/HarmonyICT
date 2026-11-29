package com.nexus.ingestion.pipeline;

import org.junit.jupiter.api.Test;

import java.util.List;

import com.nexus.ai.dto.OcrRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 原文分片器验证：段落聚合、超长硬切、分页回填、空输入与上限保护（A-2）。
 */
class SourceChunkerTest {

    @Test
    void blankInputProducesNoChunks() {
        assertTrue(SourceChunker.chunk(null, null).isEmpty());
        assertTrue(SourceChunker.chunk("   \n\n  ", List.of()).isEmpty());
    }

    @Test
    void shortAdjacentParagraphsMergeIntoOneChunk() {
        List<SourceChunker.Chunk> chunks = SourceChunker.chunk(
                "保修截止 2027-06-01\n\n\n价格 8999 元\n\n", null);

        // 短段落未达段落边界阈值，相邻段落并入同一片，首尾空白被去除
        assertEquals(1, chunks.size());
        assertEquals(0, chunks.get(0).index());
        assertEquals("保修截止 2027-06-01\n价格 8999 元", chunks.get(0).content());
        assertNull(chunks.get(0).page());
    }

    @Test
    void blankLineAfterLongParagraphSplitsChunk() {
        String paragraph = "a".repeat(SourceChunker.PARAGRAPH_BREAK_MIN_CHARS);
        List<SourceChunker.Chunk> chunks = SourceChunker.chunk(
                paragraph + "\n\n" + "下一段", null);

        assertEquals(2, chunks.size());
        assertEquals(paragraph, chunks.get(0).content());
        assertEquals("下一段", chunks.get(1).content());
        assertEquals(1, chunks.get(1).index());
    }

    @Test
    void consecutiveLinesPackUntilLimit() {
        String line = "a".repeat(300);
        List<SourceChunker.Chunk> chunks = SourceChunker.chunk(
                line + "\n" + line + "\n" + line, null);

        // 300+1+300=601 可并入一片；再加第三行 903 超限 → 第二片
        assertEquals(2, chunks.size());
        assertEquals(601, chunks.get(0).content().length());
        assertEquals(300, chunks.get(1).content().length());
    }

    @Test
    void overlongSingleLineIsHardSplitWithinLimit() {
        String longLine = "长".repeat(SourceChunker.MAX_CHUNK_CHARS * 2 + 5);
        List<SourceChunker.Chunk> chunks = SourceChunker.chunk(longLine, null);

        assertEquals(3, chunks.size());
        for (SourceChunker.Chunk chunk : chunks) {
            assertTrue(chunk.content().length() <= SourceChunker.MAX_CHUNK_CHARS);
        }
        assertEquals(SourceChunker.MAX_CHUNK_CHARS * 2 + 5,
                chunks.stream().mapToInt(c -> c.content().length()).sum());
    }

    @Test
    void pageBlocksAreMergedPerPageWithPageBackfilled() {
        List<OcrRequest.OcrResult.TextBlock> blocks = List.of(
                new OcrRequest.OcrResult.TextBlock(2, "第二页内容", 0.9),
                new OcrRequest.OcrResult.TextBlock(1, "第一页内容", 0.9),
                new OcrRequest.OcrResult.TextBlock(1, "第一页续", 0.9));
        List<SourceChunker.Chunk> chunks = SourceChunker.chunk("ignored", blocks);

        assertEquals(2, chunks.size());
        assertEquals(1, chunks.get(0).page());
        assertEquals("第一页内容\n第一页续", chunks.get(0).content());
        assertEquals(2, chunks.get(1).page());
        assertEquals("第二页内容", chunks.get(1).content());
    }

    @Test
    void chunkCountIsCappedPerSource() {
        // 每段接近上限，确保每段落一片
        String paragraph = "b".repeat(SourceChunker.MAX_CHUNK_CHARS - 1);
        StringBuilder sb = new StringBuilder();
        sb = new StringBuilder();
        for (int i = 0; i < SourceChunker.MAX_CHUNKS_PER_SOURCE + 50; i++) {
            sb.append(paragraph).append('\n');
        }
        List<SourceChunker.Chunk> chunks = SourceChunker.chunk(sb.toString(), null);

        assertEquals(SourceChunker.MAX_CHUNKS_PER_SOURCE, chunks.size());
        assertEquals(SourceChunker.MAX_CHUNKS_PER_SOURCE - 1, chunks.get(chunks.size() - 1).index());
    }
}
