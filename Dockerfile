# Build stage: compile the application into a single executable jar.
# Dependencies are downloaded in their own layer, so rebuilding after a
# source-only change takes seconds.
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY settings.xml pom.xml ./
RUN mvn -s settings.xml -q -B dependency:go-offline
COPY src src
RUN mvn -s settings.xml -q -B -DskipTests package && cp target/tomato-live-backend-*.jar app.jar

# Runtime stage: slim JRE image with only the jar.
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S app && adduser -S app -G app
COPY --from=build /app/app.jar app.jar
USER app
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
