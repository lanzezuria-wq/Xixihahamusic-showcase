# =============================================================
#  Music Dreamer 多模块统一构建镜像
#  用法（每个服务都跑同一份 Dockerfile，靠 --build-arg 区分）：
#    docker build --build-arg MODULE=music-gateway \
#                 --build-arg SERVER_PORT=8080 -t music-gateway .
#  在 docker-compose.yml 里已配置好，无需手动执行。
# =============================================================

# ---------- Stage 1: 编译 ----------
FROM maven:3.9-eclipse-temurin-17 AS builder

ARG MODULE

WORKDIR /build

# 配置阿里云 Maven 镜像（避免国外仓库卡顿）
RUN mkdir -p /root/.m2 && \
    echo '<settings xmlns="http://maven.apache.org/SETTINGS/1.0.0">' > /root/.m2/settings.xml && \
    echo '  <mirrors>' >> /root/.m2/settings.xml && \
    echo '    <mirror>' >> /root/.m2/settings.xml && \
    echo '      <id>aliyun</id>' >> /root/.m2/settings.xml && \
    echo '      <name>aliyun maven</name>' >> /root/.m2/settings.xml && \
    echo '      <url>https://maven.aliyun.com/repository/public</url>' >> /root/.m2/settings.xml && \
    echo '      <mirrorOf>central</mirrorOf>' >> /root/.m2/settings.xml && \
    echo '    </mirror>' >> /root/.m2/settings.xml && \
    echo '  </mirrors>' >> /root/.m2/settings.xml && \
    echo '</settings>' >> /root/.m2/settings.xml

# 先只复制 pom 文件，让依赖层在源码未变更时命中缓存
COPY pom.xml .
COPY music-common/pom.xml     ./music-common/
COPY music-gateway/pom.xml    ./music-gateway/
COPY music-auth/pom.xml       ./music-auth/
COPY music-user/pom.xml       ./music-user/
COPY music-file/pom.xml       ./music-file/

# 预下载依赖（命中缓存）
RUN mvn -B -q -pl ${MODULE} -am dependency:go-offline || true

# 再复制源码
COPY music-common  ./music-common
COPY music-gateway ./music-gateway
COPY music-auth    ./music-auth
COPY music-user    ./music-user
COPY music-file    ./music-file

# 仅打包目标模块（-am 会自动构建其依赖，比如 music-common）
RUN mvn -B -pl ${MODULE} -am clean package -DskipTests

# ---------- Stage 2: 运行时 ----------
FROM eclipse-temurin:17-jre-jammy

ARG MODULE
ARG SERVER_PORT=8080

# 时区与中文环境
ENV TZ=Asia/Shanghai \
    LANG=zh_CN.UTF-8 \
    LANGUAGE=zh_CN:zh \
    LC_ALL=zh_CN.UTF-8 \
    JAVA_OPTS="-Xms256m -Xmx512m -XX:+UseG1GC -Dfile.encoding=UTF-8"

WORKDIR /app

# 从构建阶段拷贝最终的可执行 jar（胖 jar，所有依赖已打进 BOOT-INF/lib）
COPY --from=builder /build/${MODULE}/target/${MODULE}-*.jar /app/app.jar

EXPOSE ${SERVER_PORT}

# shell 形式以便展开 $JAVA_OPTS
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
