# syntax=docker/dockerfile:1
FROM eclipse-temurin:17-jdk-jammy AS build
WORKDIR /build
COPY gradlew build.gradle settings.gradle ./
COPY gradle/wrapper/ gradle/wrapper/
COPY src/main/java/ src/main/java/
COPY src/main/resources/ src/main/resources/
COPY deploy/scripts/EmptyDatabaseBootstrap.java /bootstrap/EmptyDatabaseBootstrap.java
RUN chmod 0755 gradlew \
    && ./gradlew --no-daemon -Dorg.gradle.jvmargs="-Xmx384m -XX:MaxMetaspaceSize=256m" bootJar -x test \
    && mkdir -p /out/bootstrap /extract \
    && cp build/libs/*-SNAPSHOT.jar /out/app.jar \
    && javac --release 17 -d /out/bootstrap /bootstrap/EmptyDatabaseBootstrap.java \
    && cd /extract \
    && driver="$(jar tf /out/app.jar | awk '/^BOOT-INF\/lib\/mysql-connector-j-[^/]+\.jar$/ { print }')" \
    && test -n "$driver" \
    && test "$(printf '%s\n' "$driver" | wc -l)" -eq 1 \
    && jar xf /out/app.jar "$driver" \
    && cp "$driver" /out/mysql-driver.jar

FROM eclipse-temurin:17-jre-jammy AS runtime
RUN apt-get update \
    && apt-get install -y --no-install-recommends ca-certificates curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --gid 10001 morrow \
    && useradd --uid 10001 --gid 10001 --no-create-home --shell /usr/sbin/nologin morrow
WORKDIR /opt/morrow
COPY --from=build /out/app.jar /out/mysql-driver.jar ./
COPY --from=build /out/bootstrap/ ./bootstrap/
COPY --chmod=0555 deploy/scripts/entrypoint.sh /usr/local/bin/morrow-entrypoint
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["/usr/local/bin/morrow-entrypoint"]
CMD ["serve"]
