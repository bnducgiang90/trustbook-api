FROM node:22-bookworm AS web
WORKDIR /web
# Pin the accounting portal to its reviewed Git commit.
ARG PORTAL_REV=c40f0754fdd63ac7da04c73e44191ef77f5357d0
RUN git init -q && git remote add origin https://github.com/bnducgiang90/trustbook-fe.git \
    && git fetch --depth=1 origin "$PORTAL_REV" && git checkout --detach FETCH_HEAD
RUN npm ci --legacy-peer-deps
# Public support address shown on the contact page and footer. Empty hides it.
ARG VUE_APP_SUPPORT_EMAIL=
ENV VUE_APP_SUPPORT_EMAIL=$VUE_APP_SUPPORT_EMAIL
RUN NODE_OPTIONS=--openssl-legacy-provider npm run build:prod

FROM maven:3.9-eclipse-temurin-17 AS api
WORKDIR /build
COPY pom.xml .
COPY src ./src
COPY --from=web /web/dist/index.html /web/dist/favicon.ico ./src/main/resources/static/
COPY --from=web /web/dist/static ./src/main/resources/static/static
COPY --from=web /web/dist/brand ./src/main/resources/static/brand
RUN mvn -B package -DskipTests

FROM eclipse-temurin:17-jre
WORKDIR /app
RUN useradd --system --user-group app && mkdir logs && chown app:app logs
COPY --from=api /build/target/*.jar /app/app.jar
COPY deploy/render/start.sh /app/start.sh
USER app
ENTRYPOINT ["sh", "/app/start.sh"]
