FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY pom.xml ./
COPY gateway/pom.xml gateway/pom.xml
COPY services/learning-profile-service/pom.xml services/learning-profile-service/pom.xml
COPY services/content-service/pom.xml services/content-service/pom.xml
COPY services/practice-service/pom.xml services/practice-service/pom.xml
COPY services/assessment-service/pom.xml services/assessment-service/pom.xml
COPY services/ai-tutor-service/pom.xml services/ai-tutor-service/pom.xml
COPY gateway gateway
COPY services services
ARG MODULE
RUN --mount=type=cache,target=/root/.m2 mvn -B -pl ${MODULE} -am package -DskipTests && cp ${MODULE}/target/*.jar /app.jar

FROM eclipse-temurin:21.0.13.1_2-jre-alpine
RUN addgroup -S bandup && adduser -S -G bandup bandup && apk add --no-cache curl
WORKDIR /app
COPY --from=build --chown=bandup:bandup /app.jar ./app.jar
USER bandup
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=65 -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
