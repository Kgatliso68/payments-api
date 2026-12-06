# ---- build stage ----
FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace
ENV MAVEN_OPTS="-Daether.connector.http.retryHandler.count=10 -Daether.connector.connectTimeout=15000 -Daether.connector.requestTimeout=60000"
COPY mvnw pom.xml ./
COPY .mvn .mvn
RUN sed -i 's/\r$//' mvnw && chmod +x mvnw
COPY src src
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B package -DskipTests

# ---- runtime stage ----
FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --create-home appuser
COPY --from=build /workspace/target/*.jar app.jar
USER appuser
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]