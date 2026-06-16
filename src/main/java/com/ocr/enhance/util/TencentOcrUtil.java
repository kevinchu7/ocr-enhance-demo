package com.ocr.enhance.util;

import com.tencentcloudapi.common.Credential;
import com.tencentcloudapi.common.exception.TencentCloudSDKException;
import com.tencentcloudapi.common.profile.ClientProfile;
import com.tencentcloudapi.common.profile.HttpProfile;
import com.tencentcloudapi.ocr.v20181119.OcrClient;
import com.tencentcloudapi.ocr.v20181119.models.GeneralBasicOCRRequest;
import com.tencentcloudapi.ocr.v20181119.models.GeneralBasicOCRResponse;
import com.tencentcloudapi.ocr.v20181119.models.TextDetection;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 腾讯云通用印刷体OCR工具类
 */
@Slf4j
@Component
public class TencentOcrUtil {

    @Value("${tencent.ocr.secret-id}")
    private String secretId;

    @Value("${tencent.ocr.secret-key}")
    private String secretKey;

    @Value("${tencent.ocr.region:ap-guangzhou}")
    private String region;

    @Value("${tencent.ocr.timeout:30}")
    private int timeout;

    /**
     * 调用腾讯云通用印刷体OCR识别图片文字
     * @param imageBase64 图片Base64编码（不含前缀）
     * @return 识别的原始文本（多行用\n分隔）
     */
    public String recognize(String imageBase64) throws TencentCloudSDKException {
        log.info("开始调用腾讯云OCR, region: {}, timeout: {}s", region, timeout);

        // 创建认证对象
        Credential cred = new Credential(secretId, secretKey);

        // 配置HTTP参数
        HttpProfile httpProfile = new HttpProfile();
        httpProfile.setConnTimeout(timeout);
        httpProfile.setReadTimeout(timeout);
        httpProfile.setWriteTimeout(timeout);

        // 配置Client
        ClientProfile clientProfile = new ClientProfile();
        clientProfile.setHttpProfile(httpProfile);

        // 构建请求
        OcrClient client = new OcrClient(cred, region, clientProfile);
        GeneralBasicOCRRequest req = new GeneralBasicOCRRequest();
        req.setImageBase64(imageBase64);

        // 调用接口
        GeneralBasicOCRResponse resp = client.GeneralBasicOCR(req);

        // 拼接识别文本
        TextDetection[] textDetections = resp.getTextDetections();
        if (textDetections == null || textDetections.length == 0) {
            log.warn("腾讯云OCR未识别到任何文字");
            return "";
        }

        StringBuilder sb = new StringBuilder();
        for (TextDetection detection : textDetections) {
            String text = detection.getDetectedText();
            if (text != null && !text.isEmpty()) {
                if (sb.length() > 0) {
                    sb.append("\n");
                }
                sb.append(text);
            }
        }

        String result = sb.toString();
        log.info("腾讯云OCR识别完成, 识别到{}个文本块, 总长度: {}字符", textDetections.length, result.length());
        return result;
    }
}
