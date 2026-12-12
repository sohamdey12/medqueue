package com.medqueue.identity.web;

import com.medqueue.identity.application.DirectoryPage;
import com.medqueue.identity.application.IdentityDirectoryService;
import com.medqueue.identity.infrastructure.BrowserAccounts;
import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/hospitals")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class IdentityDirectoryController {
    private final IdentityDirectoryService directory;
    private final BrowserProblems problems;

    IdentityDirectoryController(IdentityDirectoryService directory, BrowserProblems problems) {
        this.directory = directory;
        this.problems = problems;
    }

    @GetMapping
    Object hospitals(HttpServletRequest request, HttpServletResponse response) throws IOException {
        try {
            validateQuery(request, Set.of("page", "size", "q"));
            return directory.hospitals(page(request), request.getParameter("q"));
        } catch (IllegalArgumentException invalid) {
            problems.write(request, response, 400, "VALIDATION_FAILED", "Invalid directory query.");
        } catch (DataAccessException | TransactionException unavailable) {
            problems.write(request, response, 503, "TEMPORARILY_UNAVAILABLE", "Directory service unavailable.");
        }
        return null;
    }

    @GetMapping("/{h}/staff")
    Object staff(@PathVariable("h") String hospitalId, HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        try {
            validateQuery(request, Set.of("page", "size", "role"));
            var hospital = UUID.fromString(hospitalId);
            if (!hospital.toString().equalsIgnoreCase(hospitalId)) throw new IllegalArgumentException("Invalid UUID.");
            var actor = (BrowserAccounts.CurrentAccount) request.getAttribute(BrowserSessionFilter.ACCOUNT);
            return directory.staff(actor, hospital, request.getParameter("role"), page(request));
        } catch (IdentityDirectoryService.Denied denied) {
            switch (denied.decision()) {
                case AUTH_REQUIRED -> problems.write(request, response, 401, "AUTH_REQUIRED", "Authentication required.");
                case FORBIDDEN -> problems.write(request, response, 403, "FORBIDDEN", "Access denied.");
                case NOT_FOUND -> problems.write(request, response, 404, "NOT_FOUND", "Resource not found.");
                default -> throw new IllegalStateException("Unexpected authorization decision.");
            }
        } catch (IllegalArgumentException invalid) {
            problems.write(request, response, 400, "VALIDATION_FAILED", "Invalid directory query or identifier.");
        } catch (DataAccessException | TransactionException unavailable) {
            problems.write(request, response, 503, "TEMPORARILY_UNAVAILABLE", "Directory service unavailable.");
        }
        return null;
    }

    private static void validateQuery(HttpServletRequest request, Set<String> allowed) {
        request.getParameterMap().forEach((key, values) -> {
            if (!allowed.contains(key) || values.length != 1) throw new IllegalArgumentException("Invalid query.");
        });
    }

    private static DirectoryPage.Request page(HttpServletRequest request) {
        return new DirectoryPage.Request(number(request.getParameter("page"), 0), number(request.getParameter("size"), 20));
    }

    private static int number(String value, int fallback) {
        if (value == null) return fallback;
        if (!value.matches("[0-9]{1,10}")) throw new IllegalArgumentException("Invalid number.");
        return Integer.parseInt(value);
    }
}
