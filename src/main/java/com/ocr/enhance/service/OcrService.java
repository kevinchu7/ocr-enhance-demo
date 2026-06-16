package com.ocr.enhance.service;

import com.ocr.enhance.dto.OcrResponse;
import org.springframework.web.multipart.MultipartFile;

/**
 * OCR识别业务接口
 */
public interface OcrService {

    /**
     * 处理OCR识别（本地上传图片）
     * @param file 本地图片文件
     * @return OCR识别增强结果
     */
    OcrResponse processLocalImage(MultipartFile file);

    /**
     * 处理OCR识别（外网URL图片）
     * @param imgUrl 外网图片URL
     * @return OCR识别增强结果
     */
    OcrResponse processUrlImage(String imgUrl);
}
