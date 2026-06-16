package com.ocr.enhance.service.impl;

import com.ocr.enhance.dto.OcrResponse;
import com.ocr.enhance.service.OcrService;
import com.ocr.enhance.util.DeepSeekAiUtil;
import com.ocr.enhance.util.DeepSeekAiUtil.DeepSeekResult;
import com.ocr.enhance.util.ImageUtil;
import com.ocr.enhance.util.TencentOcrUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.Base64;

/**
 * OCR识别业务实现 - 固定串行调用链路:
 * 上传图片 → 校验+压缩 → 腾讯云OCR → DeepSeek处理 → 返回结果 → 销毁资源
 */
@Slf4j
@Service
public class OcrServiceImpl implements OcrService {

    @Autowired
    private TencentOcrUtil tencentOcrUtil;

    @Autowired
    private DeepSeekAiUtil deepSeekAiUtil;

    @Autowired
    private ImageUtil imageUtil;

    @Override
    public OcrResponse processLocalImage(MultipartFile file) {
        File tempFile = null;
        try {
            // 1. 格式校验
            String originalFilename = file.getOriginalFilename();
            if (!imageUtil.isValidFormat(originalFilename)) {
                throw new IllegalArgumentException("图片格式仅支持jpg/png/jpeg");
            }
            // 2. 大小校验
            if (!imageUtil.isValidSize(file.getSize())) {
                throw new IllegalArgumentException("图片大小超过8MB限制");
            }

            // 3. 保存到临时目录
            String suffix = originalFilename.substring(originalFilename.lastIndexOf('.'));
            tempFile = File.createTempFile("ocr_", suffix, new File(imageUtil.getTempDir()));
            file.transferTo(tempFile);
            log.info("临时文件保存: {}", tempFile.getAbsolutePath());

            // 4. 核心处理
            return processImage(tempFile, true);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            log.error("本地图片OCR处理失败", e);
            throw new RuntimeException("OCR处理失败: " + e.getMessage(), e);
        } finally {
            // 5. 同步强制删除临时文件
            imageUtil.deleteTempFile(tempFile);
        }
    }

    @Override
    public OcrResponse processUrlImage(String imgUrl) {
        try {
            // 1. URL校验
            if (!imageUtil.isValidRemoteUrl(imgUrl)) {
                throw new IllegalArgumentException("图片URL不合法，仅支持http/https外网图片链接");
            }

            // 2. 下载图片到内存（不落盘）
            byte[] imageData = imageUtil.downloadImageFromUrl(imgUrl);

            // 3. 校验文件大小
            if (!imageUtil.isValidSize(imageData.length)) {
                throw new IllegalArgumentException("图片大小超过8MB限制");
            }

            // 4. 从内存流处理
            return processImageBytes(imageData);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            log.error("URL图片OCR处理失败", e);
            throw new RuntimeException("OCR处理失败: " + e.getMessage(), e);
        }
    }

    /**
     * 从临时文件处理OCR
     */
    private OcrResponse processImage(File imageFile, boolean isLocal) throws Exception {
        try (FileInputStream fis = new FileInputStream(imageFile);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int len;
            while ((len = fis.read(buffer)) != -1) {
                bos.write(buffer, 0, len);
            }
            return processImageBytes(bos.toByteArray());
        }
    }

    /**
     * 核心OCR处理流程（字节数组输入，零落盘）
     */
    private OcrResponse processImageBytes(byte[] imageData) throws Exception {
        long startTime = System.currentTimeMillis();

        // Step 1: 图片压缩
        byte[] processedData = imageUtil.compressImage(imageData);

        // Step 2: 图片增强（降噪+扶正）- 提升OCR识别率
        byte[] enhancedData = processedData;
        try {
            ByteArrayInputStream bis = new ByteArrayInputStream(processedData);
            BufferedImage originalImage = ImageIO.read(bis);
            bis.close();
            if (originalImage != null) {
                BufferedImage enhanced = imageUtil.enhanceImage(originalImage);
                ByteArrayOutputStream bos2 = new ByteArrayOutputStream();
                ImageIO.write(enhanced, "jpg", bos2);
                enhancedData = bos2.toByteArray();
            }
        } catch (Exception e) {
            log.warn("图片增强失败，使用压缩后原图: {}", e.getMessage());
        }

        // Step 3: 转Base64
        String imageBase64 = imageUtil.toBase64(enhancedData);

        // Step 4: 调用腾讯云OCR
        String rawText = tencentOcrUtil.recognize(imageBase64);
        if (rawText == null || rawText.trim().isEmpty()) {
            // OCR识别为空时返回基础结果
            long endTime = System.currentTimeMillis();
            return OcrResponse.builder()
                    .rawText("")
                    .fixText("")
                    .summary("（OCR未能识别到文字内容）")
                    .top5Keyword(java.util.Collections.emptyList())
                    .imgPreview("data:image/jpeg;base64," + imageBase64)
                    .build();
        }

        // Step 5: 调用DeepSeek处理
        DeepSeekResult aiResult = deepSeekAiUtil.processOcrText(rawText);

        // Step 6: 构建返回结果
        long endTime = System.currentTimeMillis();
        log.info("OCR全流程处理完成, 耗时: {}ms", endTime - startTime);

        return OcrResponse.builder()
                .rawText(rawText)
                .fixText(aiResult.fixText)
                .summary(aiResult.summary)
                .top5Keyword(aiResult.top5Keyword)
                .imgPreview("data:image/jpeg;base64," + imageBase64)
                .build();
    }
}
