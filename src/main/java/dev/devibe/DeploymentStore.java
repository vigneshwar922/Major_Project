package dev.devibe;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** Durable deployment metadata and recent log snapshots. */
@Service
class DeploymentStore {
    private final String url;
    private final ObjectMapper json;

    DeploymentStore(ObjectMapper json) throws IOException {
        this.json = json;
        Path storage = Path.of(System.getProperty("devibe.storage", ".devibe")).toAbsolutePath();
        Files.createDirectories(storage);
        url = "jdbc:h2:file:" + storage.resolve("deployments").toString();
        try (Connection connection = connect(); var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS deployments (
                        id VARCHAR(36) PRIMARY KEY,
                        owner_email VARCHAR(254),
                        status VARCHAR(32) NOT NULL,
                        created_at VARCHAR(64) NOT NULL,
                        job_json CLOB NOT NULL,
                        log_snapshot CLOB NOT NULL
                    )
                    """);
            statement.execute("CREATE INDEX IF NOT EXISTS deployments_owner ON deployments(owner_email, created_at)");
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS deployment_events (
                        event_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                        deployment_id VARCHAR(36) NOT NULL REFERENCES deployments(id),
                        status VARCHAR(32) NOT NULL,
                        message VARCHAR(4096) NOT NULL,
                        recorded_at VARCHAR(64) NOT NULL
                    )
                    """);
        } catch (SQLException exception) {
            throw new IOException("Could not initialize deployment database.", exception);
        }
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(url, "sa", "");
    }

    List<DeploymentController.Job> load() throws IOException {
        try (Connection connection = connect();
             var statement = connection.prepareStatement("SELECT job_json FROM deployments");
             var rows = statement.executeQuery()) {
            var jobs = new ArrayList<DeploymentController.Job>();
            while (rows.next()) jobs.add(json.readValue(rows.getString(1), DeploymentController.Job.class));
            return jobs;
        } catch (SQLException exception) {
            throw new IOException("Could not load deployment history.", exception);
        }
    }

    void save(DeploymentController.Job job, String logSnapshot) throws IOException {
        try (Connection connection = connect()) {
            connection.setAutoCommit(false);
            try (var merge = connection.prepareStatement("""
                    MERGE INTO deployments (id, owner_email, status, created_at, job_json, log_snapshot)
                    KEY(id) VALUES (?, ?, ?, ?, ?, ?)
                    """);
                 var event = connection.prepareStatement("""
                    INSERT INTO deployment_events (deployment_id, status, message, recorded_at)
                    VALUES (?, ?, ?, ?)
                    """)) {
                merge.setString(1, job.id());
                merge.setString(2, job.owner());
                merge.setString(3, job.status());
                merge.setString(4, job.createdAt());
                merge.setString(5, json.writeValueAsString(job));
                merge.setString(6, logSnapshot);
                merge.executeUpdate();
                event.setString(1, job.id());
                event.setString(2, job.status());
                event.setString(3, job.message().substring(0, Math.min(4096, job.message().length())));
                event.setString(4, java.time.Instant.now().toString());
                event.executeUpdate();
                connection.commit();
            } catch (SQLException | RuntimeException exception) {
                connection.rollback();
                throw exception;
            }
        } catch (SQLException exception) {
            throw new IOException("Could not save deployment state.", exception);
        }
    }

    record Event(String status, String message, String recordedAt) {}

    List<Event> events(String id) throws IOException {
        try (Connection connection = connect();
             var statement = connection.prepareStatement("""
                     SELECT status, message, recorded_at FROM deployment_events
                     WHERE deployment_id = ? ORDER BY event_id
                     """)) {
            statement.setString(1, id);
            try (var rows = statement.executeQuery()) {
                var events = new ArrayList<Event>();
                while (rows.next()) events.add(new Event(rows.getString(1), rows.getString(2), rows.getString(3)));
                return events;
            }
        } catch (SQLException exception) {
            throw new IOException("Could not load deployment events.", exception);
        }
    }

    String logs(String id) throws IOException {
        try (Connection connection = connect();
             var statement = connection.prepareStatement("SELECT log_snapshot FROM deployments WHERE id = ?")) {
            statement.setString(1, id);
            try (var rows = statement.executeQuery()) {
                return rows.next() ? rows.getString(1) : "";
            }
        } catch (SQLException exception) {
            throw new IOException("Could not load deployment logs.", exception);
        }
    }
}
