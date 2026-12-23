# DeVibe

A Spring Boot and React platform for repository analysis and container deployment. DeVibe analyzes public GitHub repositories, prepares a Docker build from a selected application directory, builds and runs the image, checks HTTP readiness, and displays status and logs. Deployment records, status transitions, and recent log snapshots are stored in an embedded H2 database at `.devibe/deployments.mv.db`. Existing JSON deployment records are imported automatically. Repository scans are also stored in H2 per account. Verified source revisions are checked out under `.devibe/repositories/`; deployment source checkouts and live build logs are kept in per-deployment directories.

## Start locally

Install JDK 21, Maven, Node.js, and Git for repository analysis and configuration. Install Docker Desktop (or a compatible Docker engine) before executing deployments and use repositories you trust. The platform runs on the loopback interface.

From the project directory:

```sh
mvn spring-boot:run -Dspring-boot.run.arguments=--server.port=8081
```

In another terminal:

```sh
cd frontend
npm ci
printf 'DEVIBE_API_TARGET=http://127.0.0.1:8081\n' > .env.local
npm run dev
```

Open Vite's Local URL. On the first visit, select Sign up and create the workspace account using an email and a password of at least 6 characters. Subsequent visits require sign-in. Select New scan and enter a public repository URL. DeVibe verifies the default-branch commit, clones it, inspects application manifests, and saves the scan. Choose the application directory in Pipeline, review its port and HTTP health path, and click Deploy application. Deployments shows status, a persisted deployment timeline, build/container logs, the healthy application URL, and a stop action. Active deployments are monitored periodically and three failed HTTP checks mark an application unhealthy. Healthy responses restore its running or deployed status.

## Supported application profiles

- Maven applications producing one executable JAR with Java 21.
- Node.js apps with a production npm start script that honors PORT.
- FastAPI apps with requirements.txt and a main:app entry point.
- Existing Dockerfiles with the application directory as build context.

An application must listen on 0.0.0.0 inside the container. The configured health path must return a 2xx HTTP response. Applications requiring additional services, secrets, or build conventions need a compatible Dockerfile and environment setup.

## Optional Cloud Run publishing

Install and authenticate gcloud and Docker. Create an Artifact Registry Docker repository and configure Docker authentication for its hostname. Set the following environment variables before starting Spring Boot:

```sh
export DEVIBE_CLOUD_PROJECT=your-google-cloud-project
export DEVIBE_CLOUD_REGION=us-central1
export DEVIBE_CLOUD_REGISTRY=us-central1-docker.pkg.dev/your-google-cloud-project/your-repository
```

The account needs permission to push images, create public Cloud Run services, and delete services. Select Publish to public Cloud Run service in Pipeline. DeVibe builds for linux/amd64, validates the image locally, pushes it, deploys it, and health-checks the generated HTTPS URL. Stopping a deployment removes its Cloud Run service and local container. Registry images and local build artifacts remain available; cloud services and storage may incur charges.

## API

API requests require an authenticated session. Use the React sign-in page to establish it. Mutating requests also require the header `X-DeVibe-Request: 1`. Local password hashes are stored under `.devibe/account.json` and `.devibe/accounts/`. Deployment records and repository scan history are scoped to each account. Existing browser-local scan history remains visible in the dashboard.


- POST /api/repositories/analyze
- GET /api/repositories
- POST /api/deployments
- GET /api/deployments
- GET /api/deployments/{id}
- GET /api/deployments/{id}/logs
- GET /api/deployments/{id}/events
- POST /api/deployments/{id}/stop
- GET /api/deployments/capabilities

Deployment creation accepts repositoryUrl, commitSha, appDirectory, containerPort, healthPath, and publishCloud (boolean). It returns HTTP 202 and a unique deployment ID.
