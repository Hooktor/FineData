FROM maven:3.10.2-eclipse-temurin-21-noble@sha256:f42efdf68c79ca9aa8f022ec4358e340b31e2692cd3d6ac0fbe112c838c5a47b AS jdk
FROM apache/hive:standalone-metastore-4.2.1@sha256:f11de992645702a028bf514e3d23400162fff65e7480dad9722b9ef78cdc6142
USER root
COPY --from=jdk /opt/java/openjdk /opt/temurin
ENV JAVA_HOME=/opt/temurin
ENV PATH=/opt/temurin/bin:$PATH
ADD --checksum=sha256:9776fca62dfc84f312d5c1aff9791f6f3cf56d518a8eca4a3a8dca7a95ef8881 https://repo.maven.apache.org/maven2/org/postgresql/postgresql/42.7.15/postgresql-42.7.15.jar /tmp/postgresql.jar
ADD --checksum=sha256:890bf9f2a80488f7a8aa8277d64d13a9ea3a3cdff8607ef3b63a878d8b467b41 https://repo.maven.apache.org/maven2/software/amazon/awssdk/bundle/2.24.6/bundle-2.24.6.jar /opt/hive/lib/bundle-2.24.6.jar
RUN find /opt/hive -name 'postgresql-*.jar' -delete \
    && install -m 0644 /tmp/postgresql.jar /opt/hive/lib/postgresql-42.7.15.jar \
    && ln -s /opt/hadoop/share/hadoop/tools/lib/hadoop-aws-3.4.1.jar /opt/hive/lib/hadoop-aws-3.4.1.jar \
    && chmod 0644 /opt/hive/lib/bundle-2.24.6.jar \
    && rm /tmp/postgresql.jar
COPY --chmod=755 entrypoint.sh /opt/finedata/entrypoint.sh
COPY hive-site.xml /opt/finedata/hive-site.xml
USER hive
ENTRYPOINT ["/opt/finedata/entrypoint.sh"]
