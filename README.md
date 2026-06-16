# OCR 文本识别增强工具 Demo

基于SpringBoot的轻量级OCR文本处理工具Demo，对接腾讯云API与DeepSeek模型，实现图片OCR识别、文本智能纠错、摘要提取和关键词分析。

## 技术栈

| 层级 | 技术 | 版本 |
|------|------|------|
| 后端框架 | SpringBoot | 2.7.15 |
| 前端 | 纯静态 HTML5 + LayUI | 2.8 |
| OCR 引擎 | 腾讯云通用印刷体识别 SDK | 3.1.782 |
| AI 文本增强 | DeepSeek Chat API（OkHttp 调用） | — |
| 图片处理 | Thumbnailator | 0.4.19 |
| 并发控制 | Guava + JUC Semaphore | 31.1-jre |

## 项目结构

```
src/main/java/com/ocr/enhance/
├── OcrEnhanceApplication.java      # 启动类
├── config/
│   ├── WebConfig.java              # 拦截器注册、静态资源映射
│   ├── GlobalExceptionHandler.java # 全局异常处理（6 类异常精确捕获）
│   └── TempFileCleanupConfig.java  # 临时文件兜底清理 + JVM 钩子
├── interceptor/
│   └── RateLimitInterceptor.java   # 四层限流：并发→防抖→日→分钟
├── controller/
│   └── OcrController.java          # 唯一接口 POST /api/ocr/process
├── service/
│   ├── OcrService.java             # 业务接口
│   └── impl/OcrServiceImpl.java    # 核心实现：串行调用链
├── util/
│   ├── IpLimitUtil.java            # JVM 内存 IP 频次计数 + 跨天清零
│   ├── ImageUtil.java              # 图片压缩/增强/URL 安全校验
│   ├── TencentOcrUtil.java         # 腾讯云 OCR SDK 封装
│   └── DeepSeekAiUtil.java         # DeepSeek API 调用 + 固定 Prompt
└── dto/
    ├── Result.java                 # 统一响应 {code, msg, data}
    └── OcrResponse.java            # 识别结果出参

src/main/resources/
├── application.yml                 # 全量可配置参数（支持环境变量注入）
└── static/
    ├── index.html                  # 单页面全功能前端
    └── layui/                      # LayUI 2.8 本地依赖（含 iconfont）
```

## 架构设计

### 调用链路

```
用户提交图片/URL
  → 前端格式校验 + 防抖
  → RateLimitInterceptor（四层限流）
  → 后端图片校验 + 压缩 + 增强（降噪/扶正）
  → 腾讯云通用印刷体 OCR（获取原始文本）
  → DeepSeek Chat API（固定 Prompt：纠错 + 摘要 + 关键词）
  → 返回四大结果 + Base64 预览图
  → 前端渲染 + 临时文件即时删除
```

### 限流策略

纯内存实现，不依赖 Redis 等外部中间件：

| 层级 | 规则 | 超限提示 |
|------|------|---------|
| 全局并发 | 单机最多 5 个并发请求 | "服务器繁忙，请稍后再试" |
| 防抖 | 同 IP 5 秒内不可重复提交 | "请勿重复提交" |
| IP 日限 | 每 IP 每日最多 30 次 | "今日调用次数已用尽，请明日再来" |
| IP 分钟限 | 每 IP 每分钟最多 3 次（滑动窗口） | "1分钟调用次数超限，请稍后重试" |

跨天自动清零，服务重启计数归零。

### 数据安全

- 上传图片 **全程不落数据库、不写永久文件、不记日志**
- URL 图片 **纯内存流处理**，不生成临时文件
- 所有密钥通过 `application.yml` 或环境变量注入，**代码零硬编码**

### 临时文件管理

本地上传的图片仅在本机临时目录短暂停留，处理完成立即删除。三层兜底机制确保不留残留：

| 层级 | 机制 | 触发时机 | 说明 |
|------|------|---------|------|
| 即时删除 | `finally` 块 | 每次接口返回（无论成功/失败/异常） | `OcrServiceImpl.processLocalImage()` 的 finally 中调用 `ImageUtil.deleteTempFile()`，确保请求结束即删 |
| 定时清理 | `@Scheduled` | 每 30 分钟 | 扫描临时目录中以 `ocr_` 开头的残留文件，删除超过 5 分钟的（应对 JVM 被 kill -9 硬杀等极端情况） |
| JVM 钩子 | ShutdownHook + `@PreDestroy` | 正常关服 | 应用关闭前最后兜底，清理残留 |

**临时文件位置**：由 `System.getProperty("java.io.tmpdir")` 决定：

| 操作系统 | 典型路径 | 特点 |
|----------|---------|------|
| Linux | `/tmp` | 通常为 tmpfs（内存文件系统），系统重启自动清空 |
| macOS | `/var/folders/xx/.../T/` | 系统定期清理 |
| Windows | `C:\Users\<用户名>\AppData\Local\Temp\` | 磁盘持久，依赖应用自清理 |

> Docker 部署时 `/tmp` 为容器层，容器销毁后自动消失，是天然的第四层保障。

**URL 模式**：图片直接从 HTTP 连接读入 `byte[]`，用 `ByteArrayInputStream` / `ByteArrayOutputStream` 全内存流转，不调用 `File.createTempFile`，零文件残留。

### 真实 IP 获取

兼容 Nginx / CDN / 云代理场景，四级降级链：

```
X-Forwarded-For → X-Real-IP → Proxy-Client-IP → RemoteAddr
```

## 主要功能

### 后端

- **唯一接口** `POST /api/ocr/process`，`file`（本地上传）与 `imgUrl`（外网 URL）二选一互斥
- 图片预处理：压缩、轻量降噪、自动扶正歪斜图片，提升纸质拍照 OCR 准确率
- 恶意 URL 拦截：禁止内网 IP、`file://` 协议
- 双接口独立超时：腾讯云 OCR 与 DeepSeek 各有独立超时配置

### 前端

- **单页面** 纯静态实现，LayUI 2.x 极简商务风
- **全端响应式**：PC（≥1200px）/ 平板（768-1199px）/ 手机（≤767px）自适应，无横向滚动
- **三种上传方式**：点击上传、拖拽上传、Ctrl+V 剪贴板粘贴
- **四大结果卡片**：
  - AI 内容摘要（80-150 字）
  - 纠错后可复制文本（一键复制）
  - 原始 OCR 文本（只读参考）
  - TOP5 高频关键词（次数标注 + 奖牌排名）
- **关键词检索**：实时高亮匹配、大小写精准切换、取消高亮
- **双格式导出**：Markdown / Word (.doc)，含识别耗时、设备类型、图片来源
- **护眼主题**：浅色/深色一键切换，CSS 变量驱动
- **卡片折叠**：移动端优化，自由控制内容展示

## 快速开始

### 本地开发

**环境要求**：JDK 8+ / Maven 3.6+

```bash
# 1. 配置密钥 → 编辑 src/main/resources/application.yml
# 2. 启动
mvn spring-boot:run
# 3. 访问 http://localhost:8787
```

### 服务器部署（Docker）

采用 **本地打包 + build 目录** 模式：在开发机上打好 JAR，把 `build/` 目录上传服务器，服务器无需安装 Maven 或 JDK。

```bash
# ===== 步骤1：本地打包 =====
mvn clean package -DskipTests
cp target/ocr-enhance-*.jar build/ocr-enhance.jar

# ===== 步骤2：编辑 build/.env 填入真实密钥 =====
# 密钥获取地址：
#   腾讯云 SecretId/Key → https://console.cloud.tencent.com/cam/capi
#       使用前需开通 OCR 服务：https://console.cloud.tencent.com/ocr/overview
#       通用印刷体识别 API 文档：https://cloud.tencent.com/document/product/866/33526
#   DeepSeek API Key    → https://platform.deepseek.com/api_keys

# ===== 步骤3：上传 build/ 目录到服务器 =====
rsync -av build/ user@your-server:/opt/ocr-enhance/

# ===== 步骤4：服务器上启动 =====
cd /opt/ocr-enhance/build
chmod +x start.sh
./start.sh                     # 自动检测 docker-compose / docker，一键启动
```

`build/` 目录结构：
```
build/
├── ocr-enhance.jar      # 已打包的 JAR（本地 mvn package 后拷入，JAR 内含示例 application.yml）
├── .env                 # 真实配置（含密钥，通过环境变量注入容器，不上传 Git）
├── Dockerfile           # 运行时 Dockerfile（仅 JRE + JAR）
├── docker-compose.yml   # 编排文件（env_file: .env）
├── start.sh             # 启动脚本（自动检测 compose / 纯 docker）
└── logs/                # 日志挂载目录（容器内 /app/logs → 宿主机 ./logs）
```

> **配置数据流**：`.env` → Docker `--env-file` → 容器环境变量 → Spring `${VAR:default}` → 运行时配置。JAR 包内的 `application.yml` 只含示例值，真实密钥通过 `.env` 注入。

### 反向代理部署（Nginx）

```nginx
location / {
    proxy_pass http://127.0.0.1:8787;
    proxy_set_header X-Forwarded-For $remote_addr;
    proxy_set_header Host $host;
}
```

通过 `X-Forwarded-For` 头传递真实客户端 IP，确保限流计数准确。

## 可配置参数

`application.yml` 中所有配置项均支持环境变量覆盖，以下是 `.env` 中可配置的完整参数：

| 变量名 | 默认值 | 说明 |
|---|---|---|
| `SERVER_PORT` | 8787 | 服务端口 |
| `TENCENT_SECRET_ID` | — | 腾讯云 SecretId |
| `TENCENT_SECRET_KEY` | — | 腾讯云 SecretKey |
| `TENCENT_REGION` | ap-guangzhou | 腾讯云地域 |
| `TENCENT_OCR_TIMEOUT` | 30 | 腾讯云 OCR 超时（秒） |
| `DEEPSEEK_API_KEY` | — | DeepSeek API Key |
| `DEEPSEEK_API_URL` | https://api.deepseek.com/v1/chat/completions | DeepSeek 接口地址 |
| `DEEPSEEK_TIMEOUT` | 90 | DeepSeek 调用超时（秒） |
| `MAX_FILE_SIZE` | 8MB | 上传文件大小限制 |
| `RATE_LIMIT_CONCURRENT` | 5 | 全局并发上限 |
| `RATE_LIMIT_PER_MINUTE` | 3 | IP 每分钟上限 |
| `RATE_LIMIT_PER_DAY` | 30 | IP 每日上限 |
| `IMAGE_COMPRESS_MAX_WIDTH` | 1920 | 压缩后最大宽度 |
| `IMAGE_COMPRESS_QUALITY` | 0.85 | 压缩质量 |
| `LOGGING_PATH` | /app/logs | 日志输出目录 |


---
***演示项目，仅供参考🤣。***