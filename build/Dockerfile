FROM eclipse-temurin:17-jre-alpine
WORKDIR /app

# 日志目录（即使不挂载也能正常写日志）
RUN mkdir -p /app/logs

# 安全：非 root 运行
RUN addgroup -S app && adduser -S app -G app
RUN chown -R app:app /app
USER app

# 复制 JAR 和配置
COPY ocr-enhance.jar app.jar
COPY application.yml application.yml

ENV JAVA_OPTS="-Xms128m -Xmx256m"
EXPOSE 8787

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar app.jar"]
