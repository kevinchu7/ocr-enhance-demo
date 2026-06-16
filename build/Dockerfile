FROM eclipse-temurin:17-jre-alpine
WORKDIR /app

# 日志目录
RUN mkdir -p /app/logs

# 复制 JAR（配置通过 .env 环境变量注入，JAR 内含默认 application.yml）
COPY ocr-enhance.jar app.jar

ENV JAVA_OPTS="-Xms128m -Xmx256m"
EXPOSE 8787

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar app.jar"]
