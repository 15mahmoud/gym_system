FROM node:24-bookworm-slim AS frontend
WORKDIR /src
COPY frontend/package*.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/ ./
RUN npm run build

FROM maven:3.9.11-eclipse-temurin-21 AS backend
WORKDIR /src
COPY backend/pom.xml ./
COPY backend/src ./src
RUN mvn -B -ntp verify

FROM eclipse-temurin:21-jre-jammy
WORKDIR /opt/nadiorbit
COPY --from=backend /src/target/gymdesk.jar ./app.jar
COPY --from=frontend /src/dist/gymdesk/browser ./web
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java","-jar","app.jar","--spring.web.resources.static-locations=file:/opt/nadiorbit/web/"]
