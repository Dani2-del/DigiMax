FROM eclipse-temurin:17-jdk AS build
WORKDIR /workspace
COPY Pagos/ ./Pagos/
WORKDIR /workspace/Pagos
RUN chmod +x ./gradlew && ./gradlew --no-daemon bootJar -x test

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /workspace/Pagos/build/libs/*.jar /app/app.jar
USER 10001:10001
EXPOSE 8085
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
