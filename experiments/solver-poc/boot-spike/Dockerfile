# Isolated Spring Boot executable JAR native loading spike (glibc Ubuntu base)
FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/target/ortools-boot-spike-0.1.0-POC.jar /app/app.jar
USER nobody
ENTRYPOINT ["java", "-Xmx512m", "-jar", "/app/app.jar"]
