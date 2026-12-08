FROM eclipse-temurin:21-jdk-alpine AS build
WORKDIR /build
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
COPY src/ src/
RUN --mount=type=cache,target=/root/.m2 sh mvnw --batch-mode --no-transfer-progress -Dmaven.test.skip=true package

FROM eclipse-temurin:21-jre-alpine
RUN apk upgrade --no-cache && addgroup -S flowtrack && adduser -S -G flowtrack flowtrack
WORKDIR /app
COPY --from=build /build/target/flowtrack-api-*.jar app.jar
USER flowtrack
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
