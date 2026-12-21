# DeVibe

A Spring Boot and React platform for repository analysis and container deployment. DeVibe analyzes public GitHub repositories, prepares a Docker build from a selected application directory, builds and runs the image, checks HTTP readiness, and displays status and logs. Deployment records are stored in the local .devibe directory.

## Start locally

Install JDK 21, Maven, Node.js, Git, and Docker Desktop (or a compatible Docker engine). Start Docker before deploying and use repositories you trust. The platform runs on the loopback interface.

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

Open Vite's Local URL. Select New scan, enter a public repository URL, choose the application directory in Pipeline, review its port and HTTP health path, and click Deploy application. Deployments shows status, build/container logs, the healthy application URL, and a stop action.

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

- POST /api/repositories/analyze
- POST /api/deployments
- GET /api/deployments
- GET /api/deployments/{id}
- GET /api/deployments/{id}/logs
- POST /api/deployments/{id}/stop
- GET /api/deployments/capabilities

Deployment creation accepts repositoryUrl, commitSha, appDirectory, containerPort, healthPath, and publishCloud (boolean). It returns HTTP 202 and a unique deployment ID.
