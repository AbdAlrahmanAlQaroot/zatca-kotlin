FROM --platform=$BUILDPLATFORM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
COPY src src
COPY zatca-kotlin-mcp zatca-kotlin-mcp
COPY zatca-kotlin-spring-boot-starter/build.gradle.kts zatca-kotlin-spring-boot-starter/build.gradle.kts
RUN ./gradlew --no-daemon :zatca-kotlin-mcp:installDist -x test

FROM eclipse-temurin:21-jre
LABEL io.modelcontextprotocol.server.name="io.github.AbdAlrahmanAlQaroot/zatca-kotlin-mcp"
RUN groupadd --system --gid 10001 zatca && useradd --system --uid 10001 --gid zatca --no-create-home --shell /usr/sbin/nologin zatca
COPY --from=build --chown=zatca:zatca /src/zatca-kotlin-mcp/build/install/zatca-kotlin-mcp /opt/zatca-kotlin-mcp
USER zatca
ENV ZATCA_MCP_HOST=0.0.0.0 ZATCA_MCP_PORT=8080
EXPOSE 8080
ENTRYPOINT ["/opt/zatca-kotlin-mcp/bin/zatca-kotlin-mcp"]
CMD ["serve"]
