# DeVibe

DeVibe is a local deployment workspace. This first milestone inspects public GitHub repositories and displays the default branch, commit, and candidate application directories. The scan reads GitHub metadata and file names without building or running repository code. Detected files are inputs for a future deployment plan.

## Run locally

Install JDK 21 and Maven, then run from this directory:

```sh
mvn spring-boot:run
```

Start the React dashboard using the instructions in [frontend/README.md](frontend/README.md). The original Spring Boot dashboard is also available at http://127.0.0.1:8080. The first Maven run needs access to Maven Central. The scan needs access to api.github.com and uses GitHub's unauthenticated limits.

## API

```sh
curl http://127.0.0.1:8080/api/repositories/analyze \
  -H 'Content-Type: application/json' \
  -d '{"repositoryUrl":"https://github.com/spring-guides/gs-spring-boot"}'
```

The response contains the repository, branch, commit SHA, and up to 100 candidate directories with Maven, Python, npm, or Dockerfile markers.

## Next implementation milestone

Derive a DeploymentPlan from a verified Spring Boot fixture, generate a Dockerfile, and build and run it with Docker. Publish a loopback port, check the app's health endpoint, and expose job status and logs in the dashboard.
