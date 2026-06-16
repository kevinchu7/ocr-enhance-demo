package com.ocr.enhance.util;

import lombok.extern.slf4j.Slf4j;
import net.coobird.thumbnailator.Thumbnails;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.awt.image.ConvolveOp;
import java.awt.image.Kernel;
import java.io.*;
import java.net.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;

/**
 * 图片工具类：压缩、格式校验、临时文件删除、URL校验、降噪扶正
 */
@Slf4j
@Component
public class ImageUtil {

    @Value("${image.allowed-formats:jpg,jpeg,png}")
    private String allowedFormatsStr;

    @Value("${image.max-size:8388608}")
    private long maxSize;

    @Value("${image.compress-max-width:1920}")
    private int compressMaxWidth;

    @Value("${image.compress-max-height:1920}")
    private int compressMaxHeight;

    @Value("${image.compress-quality:0.85}")
    private double compressQuality;

    private Set<String> allowedFormats;

    /**
     * 获取允许的图片格式集合
     */
    private Set<String> getAllowedFormats() {
        if (allowedFormats == null) {
            allowedFormats = new HashSet<>(Arrays.asList(allowedFormatsStr.split(",")));
        }
        return allowedFormats;
    }

    /**
     * 校验图片文件名格式
     */
    public boolean isValidFormat(String filename) {
        if (filename == null || filename.isEmpty()) {
            return false;
        }
        int dotIndex = filename.lastIndexOf('.');
        if (dotIndex < 0) {
            return false;
        }
        String ext = filename.substring(dotIndex + 1).toLowerCase();
        return getAllowedFormats().contains(ext);
    }

    /**
     * 校验远程URL是否合法（仅允许http/https外网URL，禁止内网、本地协议）
     */
    public boolean isValidRemoteUrl(String urlStr) {
        if (urlStr == null || urlStr.isEmpty()) {
            return false;
        }
        try {
            URL url = new URL(urlStr);
            String protocol = url.getProtocol().toLowerCase();
            // 仅允许http/https
            if (!"http".equals(protocol) && !"https".equals(protocol)) {
                log.warn("非法协议URL: {}", protocol);
                return false;
            }
            String host = url.getHost();
            if (host == null || host.isEmpty()) {
                return false;
            }
            // 禁止内网地址
            InetAddress address = InetAddress.getByName(host);
            if (address.isLoopbackAddress() ||
                    address.isSiteLocalAddress() ||
                    address.isLinkLocalAddress() ||
                    address.isAnyLocalAddress()) {
                log.warn("内网地址被拦截: {}", host);
                return false;
            }
            // 禁止IPv4内网段: 10.x, 172.16-31.x, 192.168.x
            byte[] addr = address.getAddress();
            if (addr != null && addr.length == 4) {
                int first = addr[0] & 0xFF;
                int second = addr[1] & 0xFF;
                if (first == 10) {
                    log.warn("内网地址(10.x)被拦截: {}", host);
                    return false;
                }
                if (first == 172 && second >= 16 && second <= 31) {
                    log.warn("内网地址(172.16-31.x)被拦截: {}", host);
                    return false;
                }
                if (first == 192 && second == 168) {
                    log.warn("内网地址(192.168.x)被拦截: {}", host);
                    return false;
                }
                if (first == 127) {
                    log.warn("回环地址被拦截: {}", host);
                    return false;
                }
            }
            return true;
        } catch (Exception e) {
            log.warn("URL解析失败: {}", urlStr, e);
            return false;
        }
    }

    /**
     * 从远程URL读取图片到内存字节数组（不落盘）
     */
    public byte[] downloadImageFromUrl(String urlStr) throws IOException {
        URL url = new URL(urlStr);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(30000);
        conn.setRequestMethod("GET");
        conn.setInstanceFollowRedirects(true);
        // 检查Content-Type确保是图片
        String contentType = conn.getContentType();
        if (contentType == null || !contentType.toLowerCase().contains("image/")) {
            conn.disconnect();
            throw new IOException("URL返回的不是图片类型: " + contentType);
        }
        try (InputStream in = conn.getInputStream();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int len;
            while ((len = in.read(buffer)) != -1) {
                out.write(buffer, 0, len);
            }
            byte[] data = out.toByteArray();
            if (data.length > maxSize) {
                throw new IOException("图片大小超过限制: " + (data.length / 1024 / 1024) + "MB");
            }
            return data;
        } finally {
            conn.disconnect();
        }
    }

    /**
     * 压缩图片（保持比例，不超过最大宽高）
     */
    public byte[] compressImage(byte[] imageData) throws IOException {
        try (ByteArrayInputStream bis = new ByteArrayInputStream(imageData);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            BufferedImage originalImage = ImageIO.read(bis);
            if (originalImage == null) {
                throw new IOException("无法解析图片文件");
            }
            int width = originalImage.getWidth();
            int height = originalImage.getHeight();
            // 如果图片尺寸已经在限制内，仅做质量压缩
            if (width <= compressMaxWidth && height <= compressMaxHeight) {
                Thumbnails.of(originalImage)
                        .scale(1.0)
                        .outputFormat("jpg")
                        .outputQuality(compressQuality)
                        .toOutputStream(bos);
                return bos.toByteArray();
            }
            // 缩放到限制尺寸
            Thumbnails.of(originalImage)
                    .size(compressMaxWidth, compressMaxHeight)
                    .outputFormat("jpg")
                    .outputQuality(compressQuality)
                    .toOutputStream(bos);
            log.info("图片压缩完成: {}x{} -> 适配 {}x{}", width, height, compressMaxWidth, compressMaxHeight);
            return bos.toByteArray();
        }
    }

    /**
     * 图片降噪处理（轻量级中值滤波）
     */
    public BufferedImage denoise(BufferedImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        int imageType = image.getType() == BufferedImage.TYPE_CUSTOM ? BufferedImage.TYPE_INT_RGB : image.getType();
        BufferedImage result = new BufferedImage(width, height, imageType);
        // 3x3 均值滤波核（轻量降噪）
        float[] matrix = {
                1f / 9f, 1f / 9f, 1f / 9f,
                1f / 9f, 1f / 9f, 1f / 9f,
                1f / 9f, 1f / 9f, 1f / 9f
        };
        Kernel kernel = new Kernel(3, 3, matrix);
        ConvolveOp op = new ConvolveOp(kernel, ConvolveOp.EDGE_NO_OP, null);
        op.filter(image, result);
        return result;
    }

    /**
     * 检测并扶正歪斜图片（基于文本行投影的简单扶正）
     * 计算最佳倾斜角度（-5到5度范围内），然后旋转校正
     */
    public BufferedImage deskew(BufferedImage image) {
        int width = image.getWidth();
        int height = image.getHeight();

        // 转灰度图
        BufferedImage grayImage = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g2d = grayImage.createGraphics();
        g2d.drawImage(image, 0, 0, null);
        g2d.dispose();

        // 在-5到5度范围内搜索最佳角度
        double bestAngle = 0;
        double maxVariance = 0;

        for (double angle = -5.0; angle <= 5.0; angle += 0.5) {
            double variance = computeProjectionVariance(grayImage, angle);
            if (variance > maxVariance) {
                maxVariance = variance;
                bestAngle = angle;
            }
        }

        log.debug("检测到倾斜角度: {:.2f}度", bestAngle);

        // 如果倾斜角度小于0.2度，不处理
        if (Math.abs(bestAngle) < 0.2) {
            return image;
        }

        // 旋转校正
        double radians = Math.toRadians(bestAngle);
        double sin = Math.abs(Math.sin(radians));
        double cos = Math.abs(Math.cos(radians));
        int newWidth = (int) Math.floor(width * cos + height * sin);
        int newHeight = (int) Math.floor(height * cos + width * sin);

        BufferedImage rotated = new BufferedImage(newWidth, newHeight, image.getType());
        Graphics2D g = rotated.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        AffineTransform at = new AffineTransform();
        at.translate((newWidth - width) / 2.0, (newHeight - height) / 2.0);
        at.rotate(radians, width / 2.0, height / 2.0);
        g.drawRenderedImage(image, at);
        g.dispose();

        log.info("图片扶正完成: 倾斜{}度已校正", String.format("%.1f", bestAngle));
        return rotated;
    }

    /**
     * 计算投影方差（用于检测倾斜角度）
     */
    private double computeProjectionVariance(BufferedImage grayImage, double angle) {
        int width = grayImage.getWidth();
        int height = grayImage.getHeight();
        double radians = Math.toRadians(angle);
        double[] projection = new double[height];
        int[] counts = new int[height];

        for (int y = 0; y < height; y++) {
            double sum = 0;
            int count = 0;
            for (int x = 0; x < width; x++) {
                int shiftedX = (int) (x + y * Math.tan(radians));
                if (shiftedX >= 0 && shiftedX < width) {
                    int pixel = grayImage.getRGB(shiftedX, y) & 0xFF;
                    sum += pixel;
                    count++;
                }
            }
            projection[y] = count > 0 ? sum / count : 0;
            counts[y] = count;
        }

        // 计算方差
        double mean = 0;
        int totalCount = 0;
        for (int i = 0; i < height; i++) {
            mean += projection[i] * counts[i];
            totalCount += counts[i];
        }
        mean /= totalCount;

        double variance = 0;
        for (int i = 0; i < height; i++) {
            if (counts[i] > 0) {
                variance += Math.pow(projection[i] - mean, 2) * counts[i];
            }
        }
        return variance / totalCount;
    }

    /**
     * 图片增强处理：降噪 + 扶正（无损处理，提升OCR识别率）
     */
    public BufferedImage enhanceImage(BufferedImage image) {
        BufferedImage result = image;
        try {
            result = deskew(result);
        } catch (Exception e) {
            log.warn("图片扶正失败，使用原图", e);
        }
        try {
            result = denoise(result);
        } catch (Exception e) {
            log.warn("图片降噪失败，使用原图", e);
        }
        return result;
    }

    /**
     * 将图片字节数组转为Base64
     */
    public String toBase64(byte[] imageData) {
        return Base64.getEncoder().encodeToString(imageData);
    }

    /**
     * 删除临时文件
     */
    public void deleteTempFile(File file) {
        if (file != null && file.exists()) {
            try {
                boolean deleted = Files.deleteIfExists(file.toPath());
                if (deleted) {
                    log.debug("临时文件已删除: {}", file.getAbsolutePath());
                }
            } catch (IOException e) {
                log.warn("删除临时文件失败: {}", file.getAbsolutePath(), e);
            }
        }
    }

    /**
     * 获取系统临时目录
     */
    public String getTempDir() {
        return System.getProperty("java.io.tmpdir");
    }

    /**
     * 清理临时目录中的项目残留图片文件
     */
    public void cleanupTempImages() {
        String tmpDir = getTempDir();
        File dir = new File(tmpDir);
        File[] files = dir.listFiles((d, name) ->
                name.startsWith("ocr_") && (name.endsWith(".jpg") ||
                        name.endsWith(".jpeg") || name.endsWith(".png")));
        if (files != null) {
            for (File f : files) {
                // 仅清理超过5分钟的残留文件
                if (System.currentTimeMillis() - f.lastModified() > 300_000L) {
                    deleteTempFile(f);
                }
            }
        }
    }

    /**
     * 校验文件大小
     */
    public boolean isValidSize(long size) {
        return size <= maxSize;
    }
}
