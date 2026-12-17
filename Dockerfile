# ---------- 阶段1：前端构建 ----------
FROM node:22-alpine AS frontend
WORKDIR /fe
COPY frontend/package*.json ./
RUN npm config set registry https://registry.npmmirror.com && (npm ci || npm install)
COPY frontend/ ./
RUN npm run build

# ---------- 阶段2：后端打包（前端静态资源打进 jar） ----------
FROM maven:3.9-eclipse-temurin-21 AS backend
WORKDIR /build
COPY backend/pom.xml backend/pom.xml
RUN mvn -f backend/pom.xml -q -DskipTests dependency:go-offline || true
COPY backend/src backend/src
COPY --from=frontend /fe/dist backend/src/main/resources/static
RUN mvn -f backend/pom.xml -q -DskipTests package

# ---------- 阶段3：运行时 ----------
FROM eclipse-temurin:21-jre
WORKDIR /app
ENV TZ=Asia/Shanghai
COPY --from=backend /build/backend/target/agent-guard-backend-2.0.0.jar /app/app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-XX:+UseG1GC", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/app.jar"]
