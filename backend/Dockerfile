FROM maven:3.10.2-eclipse-temurin-21-noble@sha256:f42efdf68c79ca9aa8f022ec4358e340b31e2692cd3d6ac0fbe112c838c5a47b AS build
WORKDIR /workspace/backend
COPY backend/pom.xml ./
COPY --chmod=755 backend/mvnw ./
COPY backend/.mvn .mvn
COPY docs/api/openapi.yaml /workspace/docs/api/openapi.yaml
COPY backend/src src
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -ntp verify

FROM maven:3.10.2-eclipse-temurin-21-noble@sha256:f42efdf68c79ca9aa8f022ec4358e340b31e2692cd3d6ac0fbe112c838c5a47b
WORKDIR /opt/finedata
COPY --from=build /workspace/backend/target/finedata-api-0.2.0.jar app.jar
USER 1000:1000
ENTRYPOINT ["java","-jar","app.jar"]
