# DeVibe React frontend

The dashboard uses React and Vite. It sends repository scans to the Spring Boot API and loads account-scoped scan history stored by the backend.

## Run locally

From the project directory, start Spring Boot with JDK 21 and Maven.

```sh
mvn spring-boot:run
```

In a second terminal, from the frontend directory, use Node.js 22.12+ (or 20.19+).

```sh
npm ci
npm run dev
```

Open the Local URL printed by Vite and sign in to your workspace. Create your account on first use, then select **New scan**. Vite starts on port 5173 by default and tries the next available port if it is occupied. Vite proxies requests under `/api` to `http://127.0.0.1:8080`. To use another backend port, set `DEVIBE_API_TARGET` in `.env.local` and restart Vite.

Run `npm run build` to generate the static frontend in `dist/`. For production hosting, route requests under `/api` from the frontend origin to Spring Boot.
