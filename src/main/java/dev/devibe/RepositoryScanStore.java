package dev.devibe;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

@Service
class RepositoryScanStore {
    record Scan(String id, String repository, String branch, String commitSha,
                List<ProjectAnalyzerService.Candidate> candidates, String scannedAt) {}

    private final String url;
    private final ObjectMapper json;

    RepositoryScanStore(ObjectMapper json) throws IOException {
        this.json = json;
        Path storage = Path.of(System.getProperty("devibe.storage", ".devibe")).toAbsolutePath();
        java.nio.file.Files.createDirectories(storage);
        url = "jdbc:h2:file:" + storage.resolve("deployments");
        try (var connection = DriverManager.getConnection(url, "sa", "");
             var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS repository_scans (
                      id VARCHAR(36) PRIMARY KEY,
                      owner_email VARCHAR(254) NOT NULL,
                      scanned_at VARCHAR(64) NOT NULL,
                      scan_json CLOB NOT NULL
                    )
                    """);
            statement.execute("CREATE INDEX IF NOT EXISTS scans_owner ON repository_scans(owner_email, scanned_at)");
        } catch (SQLException exception) {
            throw new IOException("Could not initialize repository history.", exception);
        }
    }

    void save(String owner, Scan scan) throws IOException {
        try (var connection = DriverManager.getConnection(url, "sa", "");
             var insert = connection.prepareStatement("""
                     INSERT INTO repository_scans (id, owner_email, scanned_at, scan_json)
                     VALUES (?, ?, ?, ?)
                     """)) {
            insert.setString(1, scan.id());
            insert.setString(2, owner);
            insert.setString(3, scan.scannedAt());
            insert.setString(4, json.writeValueAsString(scan));
            insert.executeUpdate();
        } catch (SQLException exception) {
            throw new IOException("Could not store repository scan.", exception);
        }
    }

    List<Scan> list(String owner) throws IOException {
        try (var connection = DriverManager.getConnection(url, "sa", "");
             var query = connection.prepareStatement("""
                     SELECT scan_json FROM repository_scans WHERE owner_email = ?
                     ORDER BY scanned_at DESC LIMIT 100
                     """)) {
            query.setString(1, owner);
            try (var rows = query.executeQuery()) {
                var scans = new ArrayList<Scan>();
                while (rows.next()) scans.add(json.readValue(rows.getString(1), Scan.class));
                return scans;
            }
        } catch (SQLException exception) {
            throw new IOException("Could not load repository history.", exception);
        }
    }
}
