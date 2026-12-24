# Layer-cached build: dependencies are downloaded in their own layer,
# so rebuilding after a source-only change takes seconds.
FROM maven:3.9-eclipse-temurin-21
WORKDIR /app
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN ./mvnw -q -B dependency:go-offline
COPY src src
CMD ["./mvnw", "spring-boot:run"]
