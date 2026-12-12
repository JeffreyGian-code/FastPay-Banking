FROM eclipse-temurin:25.0.5.1_2-jdk-noble@sha256:e1a6ad3d4280bd8c0e501c240b51c85534caf2322a2ae9156fc64ed263f3892f AS build
WORKDIR /build

COPY .mvn/wrapper/maven-wrapper.properties .mvn/wrapper/
COPY mvnw pom.xml ./
COPY src/main/ src/main/

# Run the full Testcontainers suite separately with this same JDK and Wrapper.
RUN --mount=type=cache,id=fastpay-maven,target=/root/.m2,sharing=locked \
    sh ./mvnw -B -ntp -Dmaven.test.skip=true package

FROM eclipse-temurin:25.0.5.1_2-jre-noble@sha256:22979b66470fe2b26bfe2716793388ddcc131cc6965772f1d0383c8154138fdd

ARG FASTPAY_SOURCE_REVISION=unknown
LABEL org.opencontainers.image.title="FastPay backend" \
      org.opencontainers.image.version="0.0.1-SNAPSHOT" \
      org.opencontainers.image.revision="${FASTPAY_SOURCE_REVISION}"

WORKDIR /app
COPY --from=build --chown=0:0 --chmod=0444 /build/target/fastpay-0.0.1-SNAPSHOT.jar /app/fastpay.jar

USER 10001:10001
EXPOSE 8080
STOPSIGNAL SIGTERM
# Check readiness over loopback using Ubuntu's built-in Bash TCP support.
HEALTHCHECK --interval=10s --timeout=5s --start-period=60s --retries=3 \
    CMD ["/bin/bash", "-ec", "exec 3<>/dev/tcp/127.0.0.1/${SERVER_PORT:-8080}; printf 'GET /actuator/health/readiness HTTP/1.1\\r\\nHost: localhost\\r\\nConnection: close\\r\\n\\r\\n' >&3; read -r protocol status reason <&3; [[ \"$protocol\" == HTTP/* && \"$status\" == 200 ]]"]
ENTRYPOINT ["java", "-jar", "/app/fastpay.jar"]
