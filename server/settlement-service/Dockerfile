FROM eclipse-temurin:17-jdk-jammy AS build
WORKDIR /src
COPY . .
RUN --mount=type=cache,id=squareup-gradle,target=/root/.gradle,sharing=locked ./gradlew --no-daemon :settlement-service:installDist

FROM eclipse-temurin:17-jre-jammy
WORKDIR /app
COPY --from=build /src/settlement-service/build/install/settlement-service/ /app/
USER 10001:10001
EXPOSE 9090
ENTRYPOINT ["/app/bin/settlement-service"]
