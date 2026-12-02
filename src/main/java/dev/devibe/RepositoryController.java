package dev.devibe;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/repositories")
class RepositoryController {
    private static final Pattern URL = Pattern.compile(
            "https://github\\.com/([a-zA-Z0-9][a-zA-Z0-9-]{0,38})/([a-zA-Z0-9_.-]{1,100})/?");
    private static final Pattern SHA = Pattern.compile("[a-f0-9]{40}");
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectMapper json;

    RepositoryController(ObjectMapper json) {
        this.json = json;
    }

    record AnalyzeRequest(String repositoryUrl) {}
    record Candidate(String directory, List<String> files) {}
    record Analysis(String repository, String branch, String commitSha, List<Candidate> candidates) {}

    @PostMapping("/analyze")
    Analysis analyze(@RequestBody AnalyzeRequest request) {
        var match = URL.matcher(request.repositoryUrl() == null ? "" : request.repositoryUrl().strip());
        if (!match.matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a GitHub repository URL such as https://github.com/owner/repo.");
        }
        var name = match.group(2).replaceFirst("\\.git$", "");
        if (name.isEmpty() || name.equals(".") || name.equals("..")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a valid repository name.");
        }
        var path = "/repos/" + match.group(1) + "/" + name;
        var metadata = get(path);
        if (metadata.path("private").asBoolean()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "This version supports public repositories.");
        }
        var revision = get(path + "/commits/HEAD");
        var commit = revision.path("sha").asString("");
        var treeSha = revision.path("commit").path("tree").path("sha").asString("");
        if (!SHA.matcher(commit).matches() || !SHA.matcher(treeSha).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub did not return a valid commit.");
        }
        var tree = get(path + "/git/trees/" + treeSha + "?recursive=1");
        if (tree.path("truncated").asBoolean()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "GitHub truncated the file list. Try a smaller repository.");
        }
        return new Analysis(metadata.path("full_name").asString(), metadata.path("default_branch").asString(),
                commit, detect(tree.path("tree")));
    }

    private List<Candidate> detect(JsonNode tree) {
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
                .map(entry -> new Candidate(entry.getKey(), entry.getValue())).toList();
    }

    private JsonNode get(String path) {
        var request = HttpRequest.newBuilder(URI.create("https://api.github.com" + path))
                .timeout(Duration.ofSeconds(15))
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "DeVibe")
                .build();
        try {
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            return switch (response.statusCode()) {
                case 200 -> json.readTree(response.body());
                case 404 -> throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Public repository or default branch not found.");
                case 409 -> throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "The repository has no commits.");
                case 403, 429 -> throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "GitHub declined the request or rate-limited this connection. Try again later.");
                default -> throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub could not complete the request.");
            };
        } catch (IOException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Could not reach GitHub.", exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Repository scan interrupted.", exception);
        }
    }

    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail problem(ResponseStatusException exception) {
        return ProblemDetail.forStatusAndDetail(exception.getStatusCode(), exception.getReason());
    }
}
