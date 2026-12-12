package com.medqueue.identity.web;

import com.medqueue.identity.application.ProvisioningCommands;
import com.medqueue.identity.application.ProvisioningInput;
import com.medqueue.identity.application.TenantAccess;
import com.medqueue.identity.infrastructure.BrowserAccounts;
import java.io.IOException;
import java.util.Arrays;
import java.util.Set;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/v1")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class ProvisioningController {
    private static final int MAX_BODY_BYTES = 4096;
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY, DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final ProvisioningCommands commands;
    private final BrowserProblems problems;

    ProvisioningController(ProvisioningCommands commands, BrowserProblems problems) {
        this.commands = commands;
        this.problems = problems;
    }

    @PostMapping("/platform/hospitals")
    Object createHospital(HttpServletRequest request, HttpServletResponse response) throws IOException {
        return handle(request, response, () -> {
            var input = read(request);
            exactStrings(input, input.has("location") ? Set.of("name","zoneId","location") : Set.of("name","zoneId"));
            var result = commands.createHospital(actor(request), input.path("name").asText(), input.path("zoneId").asText(),input.has("location") ? input.path("location").asText() : null);
            response.setStatus(201);
            response.setHeader("Location", "/api/v1/platform/hospitals/" + result.id());
            return result;
        });
    }

    @PatchMapping("/platform/hospitals/{h}")
    Object changeHospital(@PathVariable("h") String hospital, HttpServletRequest request, HttpServletResponse response) throws IOException {
        return handle(request, response, () -> {
            var id = ProvisioningInput.uuid(hospital);
            var input = read(request);
            if (input.size() != 1) throw new IllegalArgumentException();
            if (input.path("name").isTextual()) return commands.changeHospital(actor(request), id, input.path("name").asText(), null);
            if (input.path("location").isTextual()) { commands.updateLocation(actor(request),id,input.path("location").asText()); response.setStatus(204); return null; }
            if (input.path("active").isBoolean()) return commands.changeHospital(actor(request), id, null, input.path("active").asBoolean());
            throw new IllegalArgumentException();
        });
    }

    @PatchMapping("/platform/accounts/{u}")
    Object deactivateAccount(@PathVariable("u") String user, HttpServletRequest request, HttpServletResponse response) throws IOException {
        return handle(request, response, () -> {
            var id = ProvisioningInput.uuid(user);
            var input = read(request);
            if (input.size() != 1 || !input.path("active").isBoolean() || input.path("active").asBoolean()) {
                throw new IllegalArgumentException();
            }
            return commands.deactivateAccount(actor(request), id);
        });
    }

    @PostMapping("/platform/hospitals/{h}/admins")
    Object grantAdministrator(@PathVariable("h") String hospital, HttpServletRequest request, HttpServletResponse response) throws IOException {
        return handle(request, response, () -> grant(request, response, hospital, true));
    }

    @PostMapping("/hospitals/{h}/staff")
    Object grantStaff(@PathVariable("h") String hospital, HttpServletRequest request, HttpServletResponse response) throws IOException {
        return handle(request, response, () -> grant(request, response, hospital, false));
    }

    private Object grant(HttpServletRequest request, HttpServletResponse response, String hospital, boolean platform) throws IOException {
        var id = ProvisioningInput.uuid(hospital);
        var input = read(request);
        var role = platform ? TenantAccess.Role.HOSPITAL_ADMIN : ProvisioningInput.subordinate(input.path("role").asText());
        boolean existing = input.has("staffUserId");
        Set<String> fields = platform
                ? (existing ? Set.of("staffUserId") : Set.of("email", "displayName", "initialPassword"))
                : (existing ? Set.of("staffUserId", "role") : Set.of("email", "displayName", "initialPassword", "role"));
        exactStrings(input, fields);
        var staff = existing ? new ProvisioningInput.StaffInput(ProvisioningInput.uuid(input.path("staffUserId").asText()), null, null, null)
                : new ProvisioningInput.StaffInput(null, input.path("email").asText(), input.path("displayName").asText(), input.path("initialPassword").asText());
        var result = commands.grant(actor(request), id, role, staff);
        response.setStatus(201);
        response.setHeader("Location", platform ? "/api/v1/platform/hospitals/" + id + "/admins/" + result.userId()
                : "/api/v1/hospitals/" + id + "/staff/" + result.userId() + "/roles/" + result.role());
        return result;
    }

    @DeleteMapping("/platform/hospitals/{h}/admins/{u}")
    Object revokeAdministrator(@PathVariable("h") String hospital, @PathVariable("u") String user,
                               HttpServletRequest request, HttpServletResponse response) throws IOException {
        return handle(request, response, () -> revoke(request, response, hospital, user, TenantAccess.Role.HOSPITAL_ADMIN));
    }

    @DeleteMapping("/hospitals/{h}/staff/{u}/roles/{role}")
    Object revokeStaff(@PathVariable("h") String hospital, @PathVariable("u") String user, @PathVariable("role") String role,
                       HttpServletRequest request, HttpServletResponse response) throws IOException {
        return handle(request, response, () -> revoke(request, response, hospital, user, ProvisioningInput.subordinate(role)));
    }

    private Object revoke(HttpServletRequest request, HttpServletResponse response, String hospital, String user,
                          TenantAccess.Role role) throws IOException {
        if (request.getInputStream().read() != -1) throw new IllegalArgumentException();
        commands.revoke(actor(request), ProvisioningInput.uuid(hospital), ProvisioningInput.uuid(user), role);
        response.setStatus(204);
        return null;
    }

    private static BrowserAccounts.CurrentAccount actor(HttpServletRequest request) {
        return (BrowserAccounts.CurrentAccount) request.getAttribute(BrowserSessionFilter.ACCOUNT);
    }

    @FunctionalInterface private interface Work { Object run() throws IOException; }
    private static final class UnsupportedType extends RuntimeException {}

    private Object handle(HttpServletRequest request, HttpServletResponse response, Work work) throws IOException {
        try {
            if (request.getQueryString() != null) throw new IllegalArgumentException();
            return work.run();
        } catch (ProvisioningCommands.Rejected denied) {
            switch (denied.code()) {
                case "AUTH_REQUIRED" -> problems.write(request, response, 401, "AUTH_REQUIRED", "Authentication required.");
                case "FORBIDDEN" -> problems.write(request, response, 403, "FORBIDDEN", "Access denied.");
                case "NOT_FOUND" -> problems.write(request, response, 404, "NOT_FOUND", "Resource not found.");
                case "VALIDATION_FAILED" -> problems.write(request, response, 400, "VALIDATION_FAILED", "Invalid provisioning input.");
                case "NAME_IN_USE" -> problems.write(request, response, 409, "NAME_IN_USE", "Hospital name unavailable.");
                case "ACCOUNT_UNAVAILABLE" -> problems.write(request, response, 409, "ACCOUNT_UNAVAILABLE", "Account unavailable.");
                case "GRANT_EXISTS" -> problems.write(request, response, 409, "GRANT_EXISTS", "Grant already exists.");
                case "UNRESOLVED_VISITS" -> problems.write(request, response, 409, "UNRESOLVED_VISITS", "Resolve future schedules before changing access.");
                case "LAST_ADMIN" -> problems.write(request, response, 409, "LAST_ADMIN", "Administrator protection prevents this operation.");
                default -> problems.write(request, response, 503, "TEMPORARILY_UNAVAILABLE", "Identity service unavailable.");
            }
        } catch (UnsupportedType unsupported) {
            problems.write(request, response, 415, "UNSUPPORTED_MEDIA_TYPE", "JSON required.");
        } catch (IllegalArgumentException invalid) {
            problems.write(request, response, 400, "VALIDATION_FAILED", "Invalid provisioning input.");
        } catch (DataAccessException | TransactionException unavailable) {
            if (com.medqueue.scheduling.application.ScheduleService.state(unavailable,"MQ001"))
                problems.write(request, response, 409, "UNRESOLVED_VISITS", "Resolve confirmed visits before changing access.");
            else problems.write(request, response, 503, "TEMPORARILY_UNAVAILABLE", "Identity service unavailable.");
        }
        return null;
    }

    private static void exactStrings(JsonNode input, Set<String> fields) {
        if (input.size() != fields.size() || fields.stream().anyMatch(field -> !input.path(field).isTextual())) {
            throw new IllegalArgumentException();
        }
    }

    private static JsonNode read(HttpServletRequest request) throws IOException {
        try {
            if (request.getContentType() == null) throw new UnsupportedType();
            var type = MediaType.parseMediaType(request.getContentType());
            if (!"application".equalsIgnoreCase(type.getType()) || !"json".equalsIgnoreCase(type.getSubtype())) throw new UnsupportedType();
        } catch (IllegalArgumentException malformedType) { throw new UnsupportedType(); }
        byte[] bytes = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
        try {
            if (bytes.length > MAX_BODY_BYTES) throw new IllegalArgumentException();
            JsonNode node = JSON.readTree(bytes);
            if (node == null || !node.isObject()) throw new IllegalArgumentException();
            return node;
        } catch (RuntimeException malformed) { throw new IllegalArgumentException("Invalid provisioning body."); }
        finally { Arrays.fill(bytes, (byte) 0); }
    }
}
