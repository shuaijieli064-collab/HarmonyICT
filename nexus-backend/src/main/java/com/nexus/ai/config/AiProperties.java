package com.nexus.ai.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * AI 能力配置。为什么不用 @Value 散落读取：模型、温度、超时、密钥来源需集中管理，
 * 且规范 6 要求关键参数走配置；环境变量通过 Spring relaxed binding 覆盖（如 NEXUS_AI_MAAS_API_KEY）。
 */
@Component
@ConfigurationProperties(prefix = "nexus.ai")
public class AiProperties {

    /** real=调用华为云；mock=本地确定性规则实现，仅用于无凭证环境跑通链路 */
    private Mode mode = Mode.REAL;

    private Maas maas = new Maas();

    private Ocr ocr = new Ocr();

    private Extraction extraction = new Extraction();

    private Ask ask = new Ask();

    public enum Mode {
        REAL, MOCK
    }

    /**
     * Ask NEXUS 问答引擎配置（最终版冲刺 P0-1）。
     * rerankEnabled 关闭后只走词面相关性排序（演示现场网络不稳时可实时关闭，省一次 MaaS 调用）。
     */
    public static class Ask {
        private boolean rerankEnabled = true;
        /** 回答最多携带的引用数 */
        private int topK = 5;
        /** 候选数低于该值不做 MaaS 重排（词面排序已足够，省一次调用） */
        private int rerankMinCandidates = 6;
        /** 送去 MaaS 重排的候选上限 */
        private int rerankCandidateLimit = 12;
        /** 问答生成温度：低温度保证忠实于证据 */
        private double answerTemperature = 0.2;

        public boolean isRerankEnabled() {
            return rerankEnabled;
        }

        public void setRerankEnabled(boolean rerankEnabled) {
            this.rerankEnabled = rerankEnabled;
        }

        public int getTopK() {
            return topK;
        }

        public void setTopK(int topK) {
            this.topK = topK;
        }

        public int getRerankMinCandidates() {
            return rerankMinCandidates;
        }

        public void setRerankMinCandidates(int rerankMinCandidates) {
            this.rerankMinCandidates = rerankMinCandidates;
        }

        public int getRerankCandidateLimit() {
            return rerankCandidateLimit;
        }

        public void setRerankCandidateLimit(int rerankCandidateLimit) {
            this.rerankCandidateLimit = rerankCandidateLimit;
        }

        public double getAnswerTemperature() {
            return answerTemperature;
        }

        public void setAnswerTemperature(double answerTemperature) {
            this.answerTemperature = answerTemperature;
        }
    }

    public static class Maas {
        /**
         * 只到域名（可含路径前缀），代码追加 completionPath。
         * 华为云中国站新旧两代 MaaS 的 path 不同（/v1 vs /v2），必须分开配置，
         * 否则把新域名填进 baseUrl 仍会请求 /v1 而 404（见 cloud-deployment-plan 3.2）。
         */
        private String baseUrl = "https://maas-api.cn-southwest-2.myhuaweicloud.com";
        /** OpenAI 兼容补完路径；默认 /v1 保持旧行为，新版 MaaS 改为 /v2/chat/completions */
        private String completionPath = "/v1/chat/completions";
        private String apiKey = "";
        private String model = "";
        private double temperature = 0.1;
        private int timeoutSeconds = 60;
        /** 单次调用最大输出 token；推理模型不封顶会持续生成 reasoning 直至读超时 */
        private int maxTokens = 2000;
        /** 是否要求模型返回 JSON（OpenAI 兼容接口的 response_format） */
        private boolean jsonResponseFormat = true;

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getCompletionPath() {
            return completionPath;
        }

        public void setCompletionPath(String completionPath) {
            this.completionPath = completionPath;
        }

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public double getTemperature() {
            return temperature;
        }

        public void setTemperature(double temperature) {
            this.temperature = temperature;
        }

        public int getTimeoutSeconds() {
            return timeoutSeconds;
        }

        public void setTimeoutSeconds(int timeoutSeconds) {
            this.timeoutSeconds = timeoutSeconds;
        }

        public int getMaxTokens() {
            return maxTokens;
        }

        public void setMaxTokens(int maxTokens) {
            this.maxTokens = maxTokens;
        }

        public boolean isJsonResponseFormat() {
            return jsonResponseFormat;
        }

        public void setJsonResponseFormat(boolean jsonResponseFormat) {
            this.jsonResponseFormat = jsonResponseFormat;
        }
    }

    public static class Ocr {
        /** OCR 服务域名，代码追加 /v2/{projectId}/ocr/general-text */
        private String endpoint = "https://ocr.cn-north-4.myhuaweicloud.com";
        /** IAM 域名，用于换取 X-Auth-Token */
        private String iamEndpoint = "https://iam.cn-north-4.myhuaweicloud.com";
        private String username = "";
        private String password = "";
        private String domainName = "";
        private String projectId = "";
        private int timeoutSeconds = 60;

        public String getEndpoint() {
            return endpoint;
        }

        public void setEndpoint(String endpoint) {
            this.endpoint = endpoint;
        }

        public String getIamEndpoint() {
            return iamEndpoint;
        }

        public void setIamEndpoint(String iamEndpoint) {
            this.iamEndpoint = iamEndpoint;
        }

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }

        public String getDomainName() {
            return domainName;
        }

        public void setDomainName(String domainName) {
            this.domainName = domainName;
        }

        public String getProjectId() {
            return projectId;
        }

        public void setProjectId(String projectId) {
            this.projectId = projectId;
        }

        public int getTimeoutSeconds() {
            return timeoutSeconds;
        }

        public void setTimeoutSeconds(int timeoutSeconds) {
            this.timeoutSeconds = timeoutSeconds;
        }
    }

    public static class Extraction {
        /** 低于该置信度的事实不返回给业务层（契约 6.1） */
        private double minConfidence = 0.50;
        /** Schema 校验失败后的重试次数（契约第 9 节） */
        private int maxRetries = 1;

        public double getMinConfidence() {
            return minConfidence;
        }

        public void setMinConfidence(double minConfidence) {
            this.minConfidence = minConfidence;
        }

        public int getMaxRetries() {
            return maxRetries;
        }

        public void setMaxRetries(int maxRetries) {
            this.maxRetries = maxRetries;
        }
    }

    public Mode getMode() {
        return mode;
    }

    public void setMode(Mode mode) {
        this.mode = mode;
    }

    public Maas getMaas() {
        return maas;
    }

    public void setMaas(Maas maas) {
        this.maas = maas;
    }

    public Ocr getOcr() {
        return ocr;
    }

    public void setOcr(Ocr ocr) {
        this.ocr = ocr;
    }

    public Extraction getExtraction() {
        return extraction;
    }

    public void setExtraction(Extraction extraction) {
        this.extraction = extraction;
    }

    public Ask getAsk() {
        return ask;
    }

    public void setAsk(Ask ask) {
        this.ask = ask;
    }
}