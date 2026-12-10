package com.medqueue.identity.web;

import com.medqueue.identity.application.LoginLimiter;
import com.medqueue.identity.application.ProfileCommands;
import com.medqueue.identity.application.ProfileInput;
import com.medqueue.identity.infrastructure.BrowserAccounts;
import java.io.IOException;
import java.time.Clock;
import java.util.Arrays;
import java.util.Set;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/v1")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class ProfileController {
    private static final int MAX_BODY_BYTES = 4096;
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY, DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final ProfileCommands commands;
    private final BrowserProblems problems;
    // Separate fixed-window buckets: registration cannot consume the login attempt budget.
    private final LoginLimiter registrations;

    ProfileController(ProfileCommands commands, BrowserProblems problems, Clock clock) {
        this.commands = commands;
        this.problems = problems;
        this.registrations = new LoginLimiter(clock, 4096);
    }

    @PostMapping("/auth/register")
    Object register(HttpServletRequest request, HttpServletResponse response) throws IOException {
        try {
            var input = read(request, Set.of("email", "displayName", "password"));
            String email = ProfileInput.email(input.path("email").asText());
            String name = ProfileInput.displayName(input.path("displayName").asText());
            String password = input.path("password").asText();
            ProfileInput.password(password);
            if (!registrations.allow(email, request.getRemoteAddr())) {
                problems.write(request, response, 429, "RATE_LIMITED", "Too many registration attempts.");
                return null;
            }
            var profile = commands.registerPatient(email, name, password);
            // The new account is not authenticated automatically. /me is accessible after its own login.
            response.setStatus(201);
            response.setHeader("Location", "/api/v1/me");
            return profile;
        } catch (ProfileCommands.AccountUnavailable conflict) {
            problems.write(request, response, 409, "ACCOUNT_UNAVAILABLE", "Account unavailable.");
        } catch (UnsupportedType unsupported) {
            problems.write(request, response, 415, "UNSUPPORTED_MEDIA_TYPE", "JSON required.");
        } catch (IllegalArgumentException invalid) {
            problems.write(request, response, 400, "VALIDATION_FAILED", "Invalid registration body.");
        } catch (DataAccessException | TransactionException unavailable) {
            problems.write(request, response, 503, "TEMPORARILY_UNAVAILABLE", "Identity service unavailable.");
        }
        return null;
    }

    @PatchMapping("/me")
    Object changeOwnDisplayName(HttpServletRequest request, HttpServletResponse response) throws IOException {
        try {
            var input = read(request, Set.of("displayName"));
            var actor = (BrowserAccounts.CurrentAccount) request.getAttribute(BrowserSessionFilter.ACCOUNT);
            var account = commands.changeOwnDisplayName(actor, input.path("displayName").asText());
            return BrowserAuthController.self(account);
        } catch (ProfileCommands.AuthenticationRequired denied) {
            problems.write(request, response, 401, "AUTH_REQUIRED", "Authentication required.");
        } catch (UnsupportedType unsupported) {
            problems.write(request, response, 415, "UNSUPPORTED_MEDIA_TYPE", "JSON required.");
        } catch (IllegalArgumentException invalid) {
            problems.write(request, response, 400, "VALIDATION_FAILED", "Invalid profile body.");
        } catch (DataAccessException | TransactionException unavailable) {
            problems.write(request, response, 503, "TEMPORARILY_UNAVAILABLE", "Identity service unavailable.");
        }
        return null;
    }

    private static final class UnsupportedType extends RuntimeException {}

    private static JsonNode read(HttpServletRequest request, Set<String> fields) throws IOException {
        try {
            if (request.getContentType() == null) throw new UnsupportedType();
            var type = MediaType.parseMediaType(request.getContentType());
            if (!"application".equalsIgnoreCase(type.getType()) || !"json".equalsIgnoreCase(type.getSubtype())) {
                throw new UnsupportedType();
            }
        } catch (IllegalArgumentException malformedType) { throw new UnsupportedType(); }
        byte[] bytes = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
        try {
            if (bytes.length > MAX_BODY_BYTES) throw new IllegalArgumentException();
            JsonNode node = JSON.readTree(bytes);
            if (node == null || !node.isObject() || node.size() != fields.size()
                    || fields.stream().anyMatch(field -> !node.path(field).isTextual())) throw new IllegalArgumentException();
            return node;
        } catch (RuntimeException malformed) {
            // Never propagate parser diagnostics, which may contain credential input.
            throw new IllegalArgumentException("Invalid identity body.");
        } finally { Arrays.fill(bytes, (byte) 0); }
    }
}
