# Isolated Linux glibc Docker build for iSM Timetables OR-Tools CP-SAT PoC
# Deliberately uses Ubuntu-based eclipse-temurin (glibc), NOT alpine (musl).
FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/target/solver-poc-0.1.0-POC.jar /app/solver-poc.jar
USER nobody
ENTRYPOINT ["java", "-Xmx1g", "-jar", "/app/solver-poc.jar"]
CMD ["all"]
