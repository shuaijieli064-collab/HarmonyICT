package com.nexus.ingestion;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.api.NexusApplication;
import com.nexus.world.entity.WorldSource;
import com.nexus.world.mapper.WorldSourceMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 契约 4.5 的真实 HTTP 层验证：local profile 走回退形态；跨用户访问返回 90002；未登录 401。
 * 预签名形态由 ObsStorageProviderTest 用真实 SDK 签名覆盖，这里不依赖云凭据。
 */
@SpringBootTest(classes = NexusApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("local")
class SourceDownloadUrlHttpIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private WorldSourceMapper sourceMapper;

    @Test
    void downloadUrlReturnsLocalFallbackAndRejectsForeignUser() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        JsonNode owner = register("dl_owner_" + suffix);
        JsonNode outsider = register("dl_out_" + suffix);
        long ownerId = owner.path("data").path("userId").asLong();
        String ownerToken = owner.path("data").path("token").asText();
        String outsiderToken = outsider.path("data").path("token").asText();

        WorldSource source = new WorldSource();
        source.setUserId(ownerId);
        source.setSourceType("upload");
        source.setFileName("warranty-invoice.pdf");
        source.setObsKey(ownerId + "/202611/" + UUID.randomUUID() + ".pdf");
        source.setMimeType("application/pdf");
        source.setFileSize(1024L);
        source.setStatus("parsed");
        source.setUploadedAt(Instant.now());
        source.setCreatedAt(Instant.now());
        source.setUpdatedAt(Instant.now());
        sourceMapper.insert(source);
        long sourceId = source.getId();

        MvcResult result = mockMvc.perform(get("/api/v1/sources/" + sourceId + "/download-url")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        JsonNode data = objectMapper.readTree(result.getResponse().getContentAsString()).path("data");
        assertEquals(String.valueOf(sourceId), data.path("sourceId").asText());
        assertEquals("local", data.path("provider").asText());
        assertEquals("/api/v1/sources/" + sourceId + "/content", data.path("url").asText());
        assertTrue(data.path("expiresAt").isMissingNode() || data.path("expiresAt").isNull(),
                "local 形态 expiresAt 应为空");

        // 跨用户：归属校验先行，返回 90002，不泄漏资源是否存在
        mockMvc.perform(get("/api/v1/sources/" + sourceId + "/download-url")
                        .header("Authorization", "Bearer " + outsiderToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(90002));

        mockMvc.perform(get("/api/v1/sources/" + sourceId + "/download-url"))
                .andExpect(status().is4xxClientError());
    }

    private JsonNode register(String username) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username
                                + "\",\"password\":\"Test@123456\",\"nickname\":\"下载直链测试\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }
}
