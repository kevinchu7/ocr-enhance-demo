package com.ocr.enhance.controller;

import com.ocr.enhance.dto.OcrResponse;
import com.ocr.enhance.dto.Result;
import com.ocr.enhance.service.OcrService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/**
 * OCR识别控制器 - 仅一个核心接口 POST /api/ocr/process
 * 入参二选一(互斥): file(本地图片) 或 imgUrl(外网URL)
 */
@Slf4j
@RestController
@RequestMapping("/api/ocr")
public class OcrController {

    @Autowired
    private OcrService ocrService;

    /**
     * OCR识别核心接口
     * @param file   本地图片文件（非必填，与imgUrl二选一）
     * @param imgUrl 外网图片HTTP链接（非必填，与file二选一）
     */
    @PostMapping("/process")
    public Result<OcrResponse> process(
            @RequestParam(value = "file", required = false) MultipartFile file,
            @RequestParam(value = "imgUrl", required = false) String imgUrl) {

        // 入参互斥校验：二选一
        boolean hasFile = file != null && !file.isEmpty();
        boolean hasUrl = imgUrl != null && !imgUrl.trim().isEmpty();

        if (!hasFile && !hasUrl) {
            return Result.error("请上传图片或填写合法图片链接");
        }
        if (hasFile && hasUrl) {
            return Result.error("请仅选择一种方式：本地上传或外网URL，不可同时使用");
        }

        // 调用服务处理
        long startTime = System.currentTimeMillis();
        OcrResponse response;
        if (hasFile) {
            log.info("收到本地图片OCR请求: filename={}, size={}bytes", file.getOriginalFilename(), file.getSize());
            response = ocrService.processLocalImage(file);
        } else {
            log.info("收到URL图片OCR请求: url={}", imgUrl.trim());
            response = ocrService.processUrlImage(imgUrl.trim());
        }
        long elapsed = System.currentTimeMillis() - startTime;
        log.info("OCR请求处理完成, 耗时: {}ms", elapsed);

        return Result.success(response);
    }
}
