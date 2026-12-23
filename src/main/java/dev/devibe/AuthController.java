package dev.devibe;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/auth")
class AuthController {
    static final String ACCOUNT = "devibe.account";
    record Credentials(String email, String password) {}
    record StoredAccount(String email, String salt, String hash) {}
    record Session(boolean authenticated, boolean setupRequired, String email, boolean primary) {}

    private final Path file = Path.of(System.getProperty("devibe.storage", ".devibe")).resolve("account.json");
    private final ObjectMapper json;
    private final SecureRandom random = new SecureRandom();
    private StoredAccount primaryAccount;
    private final Map<String, StoredAccount> accounts = new HashMap<>();
    private int failures;
    private long blockedUntil;

    AuthController(ObjectMapper json) throws IOException {
        this.json = json;
        if (Files.exists(file)) {
            primaryAccount = json.readValue(file.toFile(), StoredAccount.class);
            accounts.put(primaryAccount.email(), primaryAccount);
        }
        Path directory = file.getParent().resolve("accounts");
        if (Files.isDirectory(directory)) {
            try (var entries = Files.list(directory)) {
                for (Path entry : entries.filter(path -> path.toString().endsWith(".json")).toList()) {
                    StoredAccount account = json.readValue(entry.toFile(), StoredAccount.class);
                    accounts.put(account.email(), account);
                }
            }
        }
    }

    @GetMapping("/session")
    synchronized Session session(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        String email = session == null ? null : (String) session.getAttribute(ACCOUNT);
        return new Session(email != null, accounts.isEmpty(), email, email != null && email.equals(primaryEmail()));
    }

    @PostMapping({"/setup", "/signup"})
    synchronized Session setup(@RequestBody Credentials credentials, HttpServletRequest request) throws Exception {
        String email = normalize(credentials.email());
        if (accounts.containsKey(email)) throw error(HttpStatus.CONFLICT, "An account with this email already exists.");
        if (!email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+") || email.length() > 254
                || credentials.password() == null || credentials.password().length() < 6 || credentials.password().length() > 128) {
            throw error(HttpStatus.BAD_REQUEST, "Enter a valid email and a password of 6–128 characters.");
        }
        byte[] salt = new byte[32];
        random.nextBytes(salt);
        StoredAccount created = new StoredAccount(email, Base64.getEncoder().encodeToString(salt),
                Base64.getEncoder().encodeToString(hash(credentials.password(), salt)));
        Path destination = primaryAccount == null ? file : file.getParent().resolve("accounts").resolve(UUID.randomUUID() + ".json");
        Files.createDirectories(destination.getParent());
        try (var writer = Files.newOutputStream(destination, StandardOpenOption.CREATE_NEW)) {
            json.writeValue(writer, created);
        }
        if (primaryAccount == null) primaryAccount = created;
        accounts.put(created.email(), created);
        return establish(request, created);
    }

    @PostMapping("/signin")
    synchronized Session signin(@RequestBody Credentials credentials, HttpServletRequest request) throws Exception {
        if (accounts.isEmpty()) throw error(HttpStatus.CONFLICT, "Create an account first.");
        if (System.currentTimeMillis() < blockedUntil) throw error(HttpStatus.TOO_MANY_REQUESTS, "Too many attempts. Try again in a minute.");
        String password = credentials.password();
        if (password == null || password.length() > 128) throw error(HttpStatus.UNAUTHORIZED, "Invalid email or password.");
        StoredAccount account = accounts.get(normalize(credentials.email()));
        StoredAccount candidate = account == null ? primaryAccount : account;
        byte[] actual = hash(password, Base64.getDecoder().decode(candidate.salt()));
        boolean valid = MessageDigest.isEqual(actual, Base64.getDecoder().decode(candidate.hash())) && account != null;
        if (!valid) {
            if (++failures >= 5) {
                blockedUntil = System.currentTimeMillis() + 60_000;
                failures = 0;
            }
            throw error(HttpStatus.UNAUTHORIZED, "Invalid email or password.");
        }
        failures = 0;
        blockedUntil = 0;
        return establish(request, account);
    }

    @PostMapping("/signout")
    Session signout(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) session.invalidate();
        return session(request);
    }

    synchronized String primaryEmail() {
        return primaryAccount == null ? null : primaryAccount.email();
    }

    private Session establish(HttpServletRequest request, StoredAccount account) {
        HttpSession previous = request.getSession(false);
        if (previous != null) previous.invalidate();
        request.getSession(true).setAttribute(ACCOUNT, account.email());
        return new Session(true, false, account.email(), account.email().equals(primaryEmail()));
    }

    private byte[] hash(String password, byte[] salt) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, 600_000, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } finally {
            spec.clearPassword();
        }
    }

    private String normalize(String email) {
        return email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
    }

    private ResponseStatusException error(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }

    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail problem(ResponseStatusException exception) {
        return ProblemDetail.forStatusAndDetail(exception.getStatusCode(), exception.getReason());
    }
}
