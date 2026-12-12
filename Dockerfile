FROM node:24.23.0-bookworm-slim@sha256:f3690d9da7fcdea20facb2f14f08cbd0f6e442164d8b4bae44f11e850597b48f AS frontend
WORKDIR /src
COPY frontend/package*.json ./
RUN npm ci
COPY frontend/index.html frontend/tsconfig.json frontend/vite.config.ts ./
COPY frontend/src/ src/
RUN npm run build

FROM eclipse-temurin:21-jdk-jammy@sha256:d8f38a1b0dd10ea48bfdd161614157d29ef6154ca86371446dcd54cadcda8faf AS backend
WORKDIR /src
COPY backend/pom.xml backend/mvnw ./
COPY backend/.mvn/wrapper/maven-wrapper.properties .mvn/wrapper/
COPY backend/src/ src/
RUN sh mvnw --batch-mode package

FROM nginx:1.30.8-alpine@sha256:8eb04fe3b385090e9aa02961f77398ad09b6bf33ab07f6669a5bb7acce22c0d3
RUN apk add --no-cache openjdk21-jre-headless bash ca-certificates openssl
COPY --from=frontend /src/dist/ /srv/web/
COPY --from=backend /src/target/medqueue-0.1.0.jar /srv/app.jar
COPY infrastructure/render/start.sh infrastructure/render/nginx.conf /srv/render/
USER 10001:10001
ENTRYPOINT ["/bin/bash","/srv/render/start.sh"]
