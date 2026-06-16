package com.ocr.enhance.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * OCR识别接口出参 - 固定字段结构，前端直接渲染
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OcrResponse {

    /** 腾讯云原始未纠错OCR文本 */
    private String rawText;

    /** DeepSeek纠错排版后可复制纯净文本 */
    private String fixText;

    /** AI精简内容摘要 */
    private String summary;

    /** 全文频次前五关键词数组（从高到低排序） */
    private List<String> top5Keyword;

    /** base64图片，用于前端预览+导出报表 */
    private String imgPreview;
}
