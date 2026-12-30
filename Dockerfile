# syntax=docker/dockerfile:1
FROM maven:3.9-eclipse-temurin-21-alpine AS build

WORKDIR /workspace
COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 \
    sh -c 'delay=5; for attempt in 1 2 3 4 5; do \
      if mvn -B -ntp dependency:go-offline; then exit 0; fi; \
      if [ "$attempt" -eq 5 ]; then \
        echo "Maven dependency:go-offline failed after 5 attempts." >&2; \
        exit 1; \
      fi; \
      echo "Maven dependency:go-offline failed (attempt $attempt/5); retrying in ${delay}s..." >&2; \
      sleep "$delay"; \
      delay=$((delay * 2)); \
    done'

COPY src ./src
RUN --mount=type=cache,target=/root/.m2 \
    sh -c 'delay=5; for attempt in 1 2 3 4 5; do \
      if mvn -B -ntp package -DskipTests; then exit 0; fi; \
      if [ "$attempt" -eq 5 ]; then \
        echo "Maven package failed after 5 attempts." >&2; \
        exit 1; \
      fi; \
      echo "Maven package failed (attempt $attempt/5); retrying in ${delay}s..." >&2; \
      sleep "$delay"; \
      delay=$((delay * 2)); \
    done'

FROM eclipse-temurin:21-jre-alpine AS runtime

WORKDIR /app
RUN addgroup -S spring && adduser -S spring -G spring
COPY --from=build /workspace/target/boxscore-backend-0.0.1-SNAPSHOT.jar app.jar
USER spring:spring

EXPOSE 10000
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/app.jar"]
