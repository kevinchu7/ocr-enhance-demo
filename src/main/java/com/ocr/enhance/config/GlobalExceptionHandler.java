package com.ocr.enhance.config;

import com.ocr.enhance.dto.Result;
import com.tencentcloudapi.common.exception.TencentCloudSDKException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;

import java.io.IOException;
import java.net.SocketTimeoutException;

/**
 * 全局异常处理器
 * 统一捕获各类异常，返回友好前端文案
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /** 图片格式非法 */
    @ExceptionHandler(IllegalArgumentException.class)
    public Result<Void> handleIllegalArgument(IllegalArgumentException e) {
        log.warn("参数校验异常: {}", e.getMessage());
        return Result.error(e.getMessage());
    }

    /** 文件大小超限 */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public Result<Void> handleMaxUploadSize(MaxUploadSizeExceededException e) {
        log.warn("上传文件超限: {}", e.getMessage());
        return Result.error("图片大小超过8MB限制，请压缩后重试");
    }

    /** 文件上传异常 */
    @ExceptionHandler(MultipartException.class)
    public Result<Void> handleMultipartException(MultipartException e) {
        log.warn("文件上传异常: {}", e.getMessage());
        return Result.error("图片上传失败，请重试");
    }

    /** 腾讯云OCR SDK异常 */
    @ExceptionHandler(TencentCloudSDKException.class)
    public Result<Void> handleTencentCloudException(TencentCloudSDKException e) {
        log.error("腾讯云OCR SDK异常: {}", e.getMessage());
        String msg = e.getMessage();
        if (msg.contains("AuthFailure") || msg.contains("InvalidParameterValue")) {
            return Result.error("OCR服务密钥配置错误，请联系管理员");
        }
        if (msg.contains("RequestLimitExceeded")) {
            return Result.error("OCR服务调用频率超限，请稍后重试");
        }
        return Result.error("OCR识别服务异常，请稍后重试");
    }

    /** 网络超时异常 */
    @ExceptionHandler(SocketTimeoutException.class)
    public Result<Void> handleTimeout(SocketTimeoutException e) {
        log.error("接口超时: {}", e.getMessage());
        return Result.error("服务响应超时，请稍后重试");
    }

    /** IO异常（含DeepSeek调用失败） */
    @ExceptionHandler(IOException.class)
    public Result<Void> handleIOException(IOException e) {
        String msg = e.getMessage();
        log.error("IO异常: {}", msg);
        if (msg != null && msg.contains("DeepSeek")) {
            return Result.error("AI增强服务异常，请稍后重试");
        }
        if (msg != null && msg.contains("URL")) {
            return Result.error(msg);
        }
        return Result.error("网络请求异常，请稍后重试");
    }

    /** 缺少请求参数 */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public Result<Void> handleMissingParam(MissingServletRequestParameterException e) {
        log.warn("缺少请求参数: {}", e.getMessage());
        return Result.error("请上传图片或填写合法图片链接");
    }

    /** 通用异常兜底 */
    @ExceptionHandler(Exception.class)
    public Result<Void> handleGeneral(Exception e) {
        log.error("未捕获异常: ", e);
        return Result.error("服务器内部错误，请稍后重试");
    }
}
