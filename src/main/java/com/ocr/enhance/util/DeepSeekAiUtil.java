package com.ocr.enhance.util;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import okhttp3.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * DeepSeek大模型调用工具类
 * 使用固定Prompt调用，解析JSON结果
 */
@Slf4j
@Component
public class DeepSeekAiUtil {

    @Value("${deepseek.api-key}")
    private String apiKey;

    @Value("${deepseek.api-url:https://api.deepseek.com/v1/chat/completions}")
    private String apiUrl;

    @Value("${deepseek.timeout:90}")
    private int timeout;

    /**
     * 固定Prompt模板（一字不改，按需求文档）
     */
    private static final String FIXED_PROMPT_TEMPLATE =
            "请处理下方OCR识别文本，严格按照格式返回JSON格式结果，禁止返回多余话术：\n\n" +
                    "字段要求：" +
                    "1.fixText：修正错别字、规整换行排版后的纯净可复制文本；" +
                    "2.summary：精简业务摘要（80-150字）；" +
                    "3.top5Keyword：数组格式，全文出现频次最高的5个关键词，从高到低排序；\n\n" +
                    "待处理OCR原文：%s";

    private final OkHttpClient client;
    private final ObjectMapper objectMapper;

    public DeepSeekAiUtil() {
        this.client = new OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(90, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .build();
        this.objectMapper = new ObjectMapper();
    }

    /**
     * 调用DeepSeek大模型处理OCR文本
     *
     * @param ocrRawText OCR原始识别文本
     * @return DeepSeekResult 包含fixText, summary, top5Keyword
     */
    public DeepSeekResult processOcrText(String ocrRawText) throws IOException {
        log.info("开始调用DeepSeek大模型处理OCR文本, 原文长度: {}字符", ocrRawText.length());

        // 构建固定Prompt
        String prompt = String.format(FIXED_PROMPT_TEMPLATE, ocrRawText);

        // 构建请求JSON
        String requestJson = buildRequestJson(prompt);

        // 发起HTTP请求
        RequestBody body = RequestBody.create(requestJson, MediaType.parse("application/json; charset=utf-8"));
        Request request = new Request.Builder()
                .url(apiUrl)
                .addHeader("Authorization", "Bearer " + apiKey)
                .addHeader("Content-Type", "application/json")
                .post(body)
                .build();

        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                String errorBody = response.body() != null ? response.body().string() : "";
                log.error("DeepSeek API返回错误: code={}, body={}", response.code(), errorBody);
                throw new IOException("DeepSeek API调用失败: HTTP " + response.code() + " - " + errorBody);
            }

            String responseBody = response.body() != null ? response.body().string() : "";
            if (responseBody.isEmpty()) {
                throw new IOException("DeepSeek API返回空响应");
            }

            log.info("DeepSeek API调用成功, 响应长度: {}字符", responseBody.length());
            return parseResponse(responseBody);
        }
    }

    /**
     * 构建DeepSeek Chat Completions请求JSON
     */
    private String buildRequestJson(String prompt) throws JsonProcessingException {
        // 构建messages数组
        List<Object> messages = new ArrayList<>();

        // System message
        messages.add(new Message("system", "你是一个专业的OCR文本后处理助手，请严格按照JSON格式返回处理结果，不要返回任何额外的解释或话术。"));

        // User message
        messages.add(new Message("user", prompt));

        // 构建完整请求
        DeepSeekRequest requestBody = new DeepSeekRequest(
                "deepseek-chat",
                messages,
                0.1,    // temperature: 低温度保证稳定输出
                2000    // max_tokens
        );

        return objectMapper.writeValueAsString(requestBody);
    }

    /**
     * 解析DeepSeek返回的JSON结果
     */
    private DeepSeekResult parseResponse(String responseBody) throws IOException {
        try {
            JsonNode root = objectMapper.readTree(responseBody);
            // 提取choices[0].message.content
            JsonNode choices = root.get("choices");
            if (choices == null || !choices.isArray() || choices.size() == 0) {
                throw new IOException("DeepSeek响应中缺少choices字段");
            }

            JsonNode message = choices.get(0).get("message");
            if (message == null) {
                throw new IOException("DeepSeek响应中缺少message字段");
            }

            String content = message.get("content").asText();
            if (content == null || content.isEmpty()) {
                throw new IOException("DeepSeek响应内容为空");
            }

            // 提取JSON部分（可能被markdown代码块包裹）
            String jsonStr = extractJson(content);

            // 解析为结果对象
            JsonNode resultNode = objectMapper.readTree(jsonStr);

            String fixText = getNodeText(resultNode, "fixText");
            String summary = getNodeText(resultNode, "summary");

            List<String> top5Keyword = new ArrayList<>();
            JsonNode keywordNode = resultNode.get("top5Keyword");
            if (keywordNode != null && keywordNode.isArray()) {
                for (JsonNode kw : keywordNode) {
                    top5Keyword.add(kw.asText());
                }
            }

            log.info("DeepSeek结果解析成功: fixText长度={}, summary长度={}, keywords={}",
                    fixText.length(), summary.length(), top5Keyword.size());

            return new DeepSeekResult(fixText, summary, top5Keyword);
        } catch (JsonProcessingException e) {
            log.error("解析DeepSeek响应JSON失败: {}", responseBody);
            throw new IOException("解析DeepSeek响应失败: " + e.getMessage(), e);
        }
    }

    /**
     * 从可能包含markdown代码块的文本中提取纯JSON
     */
    private String extractJson(String content) {
        content = content.trim();
        // 移除markdown代码块标记 ```json ... ```
        if (content.startsWith("```")) {
            int start = content.indexOf("\n");
            if (start > 0) {
                content = content.substring(start + 1);
                int end = content.lastIndexOf("```");
                if (end > 0) {
                    content = content.substring(0, end);
                }
            }
        }
        return content.trim();
    }

    /**
     * 安全获取JSON节点文本
     */
    private String getNodeText(JsonNode node, String field) {
        JsonNode fieldNode = node.get(field);
        return fieldNode != null ? fieldNode.asText() : "";
    }

    // ========== 内部DTO类 ==========

    /**
     * DeepSeek处理结果
     */
    public static class DeepSeekResult {
        public final String fixText;
        public final String summary;
        public final List<String> top5Keyword;

        public DeepSeekResult(String fixText, String summary, List<String> top5Keyword) {
            this.fixText = fixText;
            this.summary = summary;
            this.top5Keyword = top5Keyword;
        }
    }

    /**
     * Chat Message
     */
    private static class Message {
        public String role;
        public String content;

        Message(String role, String content) {
            this.role = role;
            this.content = content;
        }
    }

    /**
     * DeepSeek Chat请求体
     */
    private static class DeepSeekRequest {
        public String model;
        public List<Object> messages;
        public double temperature;
        @SuppressWarnings("unused")
        public int max_tokens;

        DeepSeekRequest(String model, List<Object> messages, double temperature, int max_tokens) {
            this.model = model;
            this.messages = messages;
            this.temperature = temperature;
            this.max_tokens = max_tokens;
        }
    }
}
