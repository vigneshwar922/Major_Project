package dev.devibe;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import tools.jackson.databind.ObjectMapper;

import org.springframework.stereotype.Service;

@Service
class DeploymentConfigService {
    private final ObjectMapper json;

    DeploymentConfigService(ObjectMapper json) {
        this.json = json;
    }
    record Recommendation(String profile, Integer containerPort, String healthPath,
                          String dockerfileMode, String buildCommand, String runCommand, String note) {}

    Recommendation recommend(List<String> files) {
        if (files.contains("Dockerfile")) {
            return new Recommendation("Dockerfile", null, "/", "reuse", "docker build", "Dockerfile CMD / ENTRYPOINT",
                    "Confirm the port and health path declared by the application.");
        }
        int profiles = (files.contains("pom.xml") ? 1 : 0)
                + (files.contains("package.json") ? 1 : 0)
                + (files.contains("requirements.txt") || files.contains("pyproject.toml") ? 1 : 0);
        if (profiles != 1) {
            return new Recommendation("Ambiguous", null, "/", "review", null, null,
                    "Multiple or unknown runtime markers. Select a dedicated application directory or provide a Dockerfile.");
        }
        if (files.contains("pom.xml")) {
            return new Recommendation("Java / Maven", 8080, "/", "generate", "mvn -B -DskipTests package", "java -jar application.jar",
                    "Default Spring Boot port; requires a single executable JAR.");
        }
        if (files.contains("package.json")) {
            return new Recommendation("Node.js", 3000, "/", "generate", "npm ci (or npm install); npm run build --if-present", "npm start",
                    "Default Node.js port; application must honor PORT and have a production start script.");
        }
        if (files.contains("requirements.txt")) {
            return new Recommendation("Python / FastAPI", 8000, "/", "generate", "pip install -r requirements.txt", "uvicorn main:app --host 0.0.0.0 --port $PORT",
                    "Default FastAPI port; requires a main:app entry point.");
        }
        return new Recommendation("Python", null, "/", "review", null, null,
                "Provide requirements.txt with FastAPI and Uvicorn, or an existing Dockerfile.");
    }

    Recommendation inspect(Path app, List<String> files) throws IOException {
        Recommendation baseline = recommend(files);
        if (baseline.dockerfileMode().equals("review")) return baseline;
        if (files.contains("Dockerfile")) {
            String dockerfile = readManifest(app, "Dockerfile");
            var exposed = Pattern.compile("(?im)^\\s*EXPOSE\\s+(\\d{1,5})(?:/tcp)?\\s*$").matcher(dockerfile);
            Integer port = null;
            while (exposed.find()) {
                int current = Integer.parseInt(exposed.group(1));
                if (current < 1 || current > 65535 || (port != null && port != current)) {
                    port = null;
                    break;
                }
                port = current;
            }
            return new Recommendation(baseline.profile(), port, "/", "reuse", baseline.buildCommand(),
                    baseline.runCommand(), port == null ? baseline.note() : "Port inferred from Dockerfile EXPOSE; confirm the health path.");
        }
        if (files.contains("package.json")) {
            var manifest = json.readTree(readManifest(app, "package.json"));
            var scripts = manifest.path("scripts");
            if (scripts.path("start").asString("").isBlank()) return review("Node.js", "package.json needs a production start script or existing Dockerfile.");
            String install = Files.isRegularFile(app.resolve("package-lock.json")) ? "npm ci" : "npm install";
            String build = scripts.path("build").asString("").isBlank() ? install : install + "; npm run build";
            return new Recommendation("Node.js", 3000, "/", "generate", build, "npm start",
                    "Verified npm start script. Confirm its HTTP port and health endpoint.");
        }
        if (files.contains("pom.xml")) {
            String pom = readManifest(app, "pom.xml");
            if (!pom.contains("spring-boot")) return review("Java / Maven", "No Spring Boot marker was found in pom.xml. Supply an executable HTTP app Dockerfile.");
            String properties = readManifest(app, "src/main/resources/application.properties");
            var portMatch = Pattern.compile("(?m)^\\s*server\\.port\\s*=\\s*(\\d{1,5})\\s*$").matcher(properties);
            int port = portMatch.find() ? Integer.parseInt(portMatch.group(1)) : 8080;
            if (port < 1 || port > 65535) port = 8080;
            return new Recommendation("Spring Boot / Maven", port, "/", "generate", baseline.buildCommand(),
                    baseline.runCommand(), "Spring Boot marker found in pom.xml; requires one executable JAR. Confirm the health endpoint.");
        }
        if (files.contains("requirements.txt")) {
            String requirements = readManifest(app, "requirements.txt").toLowerCase(java.util.Locale.ROOT);
            String main = readManifest(app, "main.py");
            if (!Pattern.compile("(?m)^\\s*fastapi(?:[\\s<>=!~;\\[]|$)").matcher(requirements).find()
                    || !requirements.contains("uvicorn") || !main.contains("FastAPI(")) {
                return review("Python", "The FastAPI template requires FastAPI and Uvicorn dependencies and main.py with an app entry point.");
            }
            return new Recommendation(baseline.profile(), 8000, "/", "generate", baseline.buildCommand(),
                    baseline.runCommand(), "FastAPI dependencies and main.py found. Confirm the main:app entry point and health path.");
        }
        return baseline;
    }

    private Recommendation review(String profile, String message) {
        return new Recommendation(profile, null, "/", "review", null, null, message);
    }

    private String readManifest(Path app, String name) throws IOException {
        Path file = app.resolve(name);
        if (!Files.isRegularFile(file)) return "";
        Path resolved = file.toRealPath();
        if (!resolved.startsWith(app.toRealPath()) || Files.size(resolved) > 1_000_000) {
            throw new IOException("Cannot inspect " + name + ": file is outside the application or exceeds the analysis size limit.");
        }
        return Files.readString(resolved);
    }

    Path prepareDockerfile(Path app, Path jobDirectory, int port) throws IOException {
        Path existing = app.resolve("Dockerfile");
        if (Files.exists(existing)) {
            if (!Files.isRegularFile(existing) || !existing.toRealPath().startsWith(app.toRealPath())) {
                throw new IOException("Dockerfile must be a regular file inside the application directory.");
            }
            return existing;
        }
        List<String> markers = List.of("pom.xml", "package.json", "requirements.txt", "pyproject.toml").stream()
                .filter(name -> Files.isRegularFile(app.resolve(name))).toList();
        Recommendation plan = recommend(markers);
        if (!plan.dockerfileMode().equals("generate")) throw new IOException(plan.note());
        Path generated = jobDirectory.resolve("Dockerfile.generated");
        Files.writeString(generated, DockerTemplates.generate(app, port));
        return generated;
    }
}
