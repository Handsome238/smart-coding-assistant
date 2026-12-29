FROM eclipse-temurin:21-jdk
WORKDIR /opt/worker
COPY target/runner-java-*.jar /tmp/worker.jar
RUN jar xf /tmp/worker.jar BOOT-INF/classes BOOT-INF/lib && mv BOOT-INF/classes . && mv BOOT-INF/lib . && rm /tmp/worker.jar
ENTRYPOINT []
USER 65534:65534
WORKDIR /work
