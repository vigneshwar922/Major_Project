package dev.devibe;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.Comparator;

import org.springframework.stereotype.Service;

@Service
class RepositoryService {
    @FunctionalInterface
    interface CommandRunner {
        void run(int timeoutSeconds, String... command) throws Exception;
    }


    Path scanCheckout(String repositoryUrl, String commitSha, String id) throws Exception {
        Path root = Path.of(System.getProperty("devibe.storage", ".devibe")).toAbsolutePath().resolve("repositories");
        Files.createDirectories(root);
        Path destination = root.resolve(id);
        boolean complete = false;
        try {
            Path source = checkout(repositoryUrl, commitSha, ".", destination, this::runScanCommand);
            complete = true;
            return source;
        } finally {
            if (!complete && Files.exists(destination)) {
                try (var paths = Files.walk(destination)) {
                    for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
                }
            }
        }
    }

    private void runScanCommand(int timeoutSeconds, String... command) throws Exception {
        var builder = new ProcessBuilder(command)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.environment().put("GIT_TERMINAL_PROMPT", "0");
        builder.environment().remove("GIT_ASKPASS");
        Process process = builder.start();
        try {
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                throw new IOException("Repository checkout timed out.");
            }
            if (process.exitValue() != 0) throw new IOException("Git could not retrieve the verified repository revision.");
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    Path checkout(String repositoryUrl, String commitSha, String appDirectory, Path destination, CommandRunner runner) throws Exception {
        runner.run(60, "git", "-c", "init.templateDir=", "init", destination.toString());
        runner.run(180, "git", "-C", destination.toString(), "-c", "protocol.file.allow=never",
                "-c", "credential.helper=", "fetch", "--depth=1", repositoryUrl, commitSha);
        runner.run(60, "git", "-C", destination.toString(), "-c", "core.hooksPath=/dev/null", "checkout", "--detach", "FETCH_HEAD");
        Path app = destination.resolve(appDirectory).toRealPath();
        if (!app.startsWith(destination.toRealPath()) || !Files.isDirectory(app)) {
            throw new IOException("Application directory is outside the checkout.");
        }
        return app;
    }
}
