FROM eclipse-temurin:21-jdk-jammy AS build
WORKDIR /src
COPY . .
RUN sh mvnw --batch-mode verify

FROM eclipse-temurin:21-jre-jammy
WORKDIR /app
COPY --from=build /src/target/medqueue-0.1.0.jar app.jar
USER 10001
ENTRYPOINT ["java","-jar","app.jar"]
