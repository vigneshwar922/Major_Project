package dev.devibe;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

final class DockerTemplates {
    private DockerTemplates() {}

    static String generate(Path app, int port) throws IOException {
        if (Files.isRegularFile(app.resolve("pom.xml"))) {
            return """
                    FROM maven:3.9-eclipse-temurin-21 AS build
                    WORKDIR /app
                    COPY . .
                    RUN mvn -B -DskipTests package && set -- target/*.jar && test "$#" = 1 && cp "$1" /app/application.jar
                    FROM eclipse-temurin:21-jre
                    WORKDIR /app
                    COPY --from=build /app/application.jar .
                    USER 65532
                    EXPOSE %d
                    ENTRYPOINT ["java","-jar","application.jar"]
                    """.formatted(port);
        }
        if (Files.isRegularFile(app.resolve("package.json"))) {
            String install = Files.isRegularFile(app.resolve("package-lock.json")) ? "npm ci" : "npm install";
            return """
                    FROM node:22-bookworm-slim
                    WORKDIR /app
                    COPY . .
                    RUN %s && npm run build --if-present
                    USER node
                    EXPOSE %d
                    CMD ["npm","start"]
                    """.formatted(install, port);
        }
        if (Files.isRegularFile(app.resolve("requirements.txt"))) {
            return """
                    FROM python:3.12-slim
                    WORKDIR /app
                    COPY . .
                    RUN pip install --no-cache-dir -r requirements.txt
                    USER 65532
                    EXPOSE %d
                    CMD ["sh","-c","python -m uvicorn main:app --host 0.0.0.0 --port \"$PORT\""]
                    """.formatted(port);
        }
        throw new IOException("No supported Dockerfile template. Supply a Dockerfile, Maven POM, npm package.json, or FastAPI requirements.txt.");
    }
}
