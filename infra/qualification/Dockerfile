FROM maven:3.10.2-eclipse-temurin-21-noble@sha256:f42efdf68c79ca9aa8f022ec4358e340b31e2692cd3d6ac0fbe112c838c5a47b AS base

FROM base AS rustfs-admin
ARG TARGETARCH
RUN test "$TARGETARCH" = amd64 \
    && curl --fail --silent --show-error --location --retry 3 \
       https://github.com/rustfs/cli/releases/download/v0.1.38/rustfs-cli-linux-amd64-v0.1.38.tar.gz -o /tmp/rc.tar.gz \
    && echo '9741028f46f5f5a152da1e3257980e9c7be2714c21b5b14a8bb5ac7d93f882e9  /tmp/rc.tar.gz' | sha256sum -c - \
    && tar -xzf /tmp/rc.tar.gz -C /tmp \
    && find /tmp -type f -name rc -exec install -m 0755 {} /usr/local/bin/rc \; \
    && rc --version \
    && rm /tmp/rc.tar.gz
COPY rustfs/ /opt/finedata/
ENTRYPOINT ["bash", "/opt/finedata/init.sh"]

FROM base AS build
WORKDIR /build
COPY qualification/pom.xml .
COPY qualification/src ./src
RUN mvn -B -ntp package dependency:copy-dependencies -DincludeScope=runtime

FROM base AS qualification
WORKDIR /opt/finedata
COPY --from=build /build/target/classes ./classes
COPY --from=build /build/target/dependency ./lib
ENTRYPOINT ["java", "-Xms64m", "-Xmx384m", "-cp", "/opt/finedata/classes:/opt/finedata/lib/*", "finedata.qualification.Qualification"]
