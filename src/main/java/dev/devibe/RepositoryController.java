package dev.devibe;

import org.springframework.http.ProblemDetail;
import org.springframework.http.HttpStatus;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/repositories")
class RepositoryController {
    private final GitHubService github;
    private final RepositoryService repositories;
    private final ProjectAnalyzerService analyzer;
    private final RepositoryScanStore store;

    RepositoryController(GitHubService github, RepositoryService repositories,
                         ProjectAnalyzerService analyzer, RepositoryScanStore store) {
        this.github = github;
        this.repositories = repositories;
        this.analyzer = analyzer;
        this.store = store;
    }

    record AnalyzeRequest(String repositoryUrl) {}

    @PostMapping("/analyze")
    RepositoryScanStore.Scan analyze(@RequestBody AnalyzeRequest request, HttpServletRequest servletRequest) throws IOException {
        GitHubService.Analysis verified = github.analyze(request.repositoryUrl());
        String id = UUID.randomUUID().toString();
        try {
            var source = repositories.scanCheckout("https://github.com/" + verified.repository(), verified.commitSha(), id);
            var candidates = analyzer.inspect(source, verified.candidates());
            var scan = new RepositoryScanStore.Scan(id, verified.repository(), verified.branch(),
                    verified.commitSha(), candidates, Instant.now().toString());
            store.save(owner(servletRequest), scan);
            return scan;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Repository analysis interrupted.", exception);
        } catch (Exception exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Repository source analysis failed: " + exception.getMessage(), exception);
        }
    }

    @GetMapping
    List<RepositoryScanStore.Scan> history(HttpServletRequest request) throws IOException {
        return store.list(owner(request));
    }

    private String owner(HttpServletRequest request) {
        return (String) request.getSession(false).getAttribute(AuthController.ACCOUNT);
    }

    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail problem(ResponseStatusException exception) {
        return ProblemDetail.forStatusAndDetail(exception.getStatusCode(), exception.getReason());
    }
}
