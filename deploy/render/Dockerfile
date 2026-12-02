FROM node:22-bookworm AS web
WORKDIR /web
# Pin the accounting portal to its reviewed Git commit.
ARG PORTAL_REV=07bee01539f5e30e57ac336ce849bbe350f6f312
RUN git init -q && git remote add origin https://github.com/bnducgiang90/trustbook-fe.git \
    && git fetch --depth=1 origin "$PORTAL_REV" && git checkout --detach FETCH_HEAD
RUN npm ci --legacy-peer-deps
RUN NODE_OPTIONS=--openssl-legacy-provider npm run build:prod

FROM maven:3.9-eclipse-temurin-17 AS api
WORKDIR /build
COPY pom.xml .
COPY src ./src
COPY --from=web /web/dist/index.html /web/dist/favicon.ico ./src/main/resources/static/
COPY --from=web /web/dist/static ./src/main/resources/static/static
RUN mvn -B package -DskipTests

FROM eclipse-temurin:17-jre
WORKDIR /app
RUN useradd --system --user-group app && mkdir logs && chown app:app logs
COPY --from=api /build/target/*.jar /app/app.jar
COPY deploy/render/start.sh /app/start.sh
USER app
ENTRYPOINT ["sh", "/app/start.sh"]
