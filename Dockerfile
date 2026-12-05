# Single image running the whole app.
# The React frontend is built to static files and served by the Spring Boot backend,
# so the UI and the /api endpoints share one origin on port 8080.
#
#   docker build -t electricity-bill-review .
#   docker run -p 8080:8080 -e ANTHROPIC_API_KEY=sk-ant-... electricity-bill-review

# ---------- 1. Build the frontend ----------
FROM node:22-alpine AS frontend
WORKDIR /app/frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci
COPY frontend/ ./
RUN npm run build

# ---------- 2. Build the backend (with the frontend bundled in) ----------
FROM maven:3.9-eclipse-temurin-21 AS backend
WORKDIR /app/backend
COPY ElectricityBillReader/pom.xml ./
RUN mvn -B -q dependency:go-offline
COPY ElectricityBillReader/src ./src
# Spring Boot serves anything in classpath:/static at the site root
COPY --from=frontend /app/frontend/dist ./src/main/resources/static
RUN mvn -B -q -DskipTests package

# ---------- 3. Runtime ----------
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
# Tesseract OCR reads the bill images (see ocr.* in application.properties)
RUN apk add --no-cache tesseract-ocr tesseract-ocr-data-eng     && addgroup -S app && adduser -S app -G app
COPY --from=backend /app/backend/target/*.jar app.jar
USER app

EXPOSE 8080

# Pass API keys at run time, never bake them into the image:
#   -e ANTHROPIC_API_KEY=...   or   -e OPENAI_API_KEY=...
# Any ai.* property can be overridden with env vars, e.g. -e AI_PROVIDER=openai
ENV JAVA_OPTS=""
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
