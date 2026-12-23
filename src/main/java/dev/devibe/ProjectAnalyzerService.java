package dev.devibe;

import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

@Service
class ProjectAnalyzerService {
    record Candidate(String directory, List<String> files, DeploymentConfigService.Recommendation recommendation) {}
    private final DeploymentConfigService config;

    ProjectAnalyzerService(DeploymentConfigService config) {
        this.config = config;
    }

    List<Candidate> detect(JsonNode tree) {
        Map<String, List<String>> directories = new LinkedHashMap<>();
        for (var item : tree) {
            if (!item.path("mode").asString().matches("100(644|755)")) {
                continue;
            }
            var path = item.path("path").asString();
            var split = path.lastIndexOf('/');
            var file = path.substring(split + 1);
            var folder = split < 0 ? "." : path.substring(0, split);
            if (List.of("pom.xml", "requirements.txt", "pyproject.toml", "package.json", "Dockerfile").contains(file)) {
                directories.computeIfAbsent(folder, ignored -> new java.util.ArrayList<>()).add(file);
            }
        }
        return directories.entrySet().stream().limit(100)
                .map(entry -> new Candidate(entry.getKey(), entry.getValue(), config.recommend(entry.getValue()))).toList();
    }

    List<Candidate> inspect(Path source, List<Candidate> candidates) throws IOException {
        var inspected = new ArrayList<Candidate>();
        for (Candidate candidate : candidates) {
            try {
                Path app = source.resolve(candidate.directory()).toRealPath();
                if (!app.startsWith(source.toRealPath()) || !Files.isDirectory(app)) continue;
                inspected.add(new Candidate(candidate.directory(), candidate.files(), config.inspect(app, candidate.files())));
            } catch (IOException | RuntimeException exception) {
                inspected.add(new Candidate(candidate.directory(), candidate.files(),
                        new DeploymentConfigService.Recommendation("Review required", null, "/", "review", null, null,
                                "Application manifest could not be inspected: " + exception.getMessage())));
            }
        }
        return inspected;
    }
}
