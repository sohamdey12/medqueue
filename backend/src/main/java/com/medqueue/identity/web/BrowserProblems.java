package com.medqueue.identity.web;

import java.io.IOException;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

final class BrowserProblems {
    private final JsonMapper json;
    BrowserProblems(JsonMapper json) { this.json = json; }

    void write(HttpServletRequest request, HttpServletResponse response, int status, String code, String title)
            throws IOException {
        response.setStatus(status);
        response.setContentType("application/problem+json");
        response.setHeader("Cache-Control", "no-store");
        if (status == 429 || status == 503) response.setHeader("Retry-After", status == 429 ? "60" : "5");
        json.writeValue(response.getOutputStream(), Map.of(
                "type", "urn:medqueue:" + code.toLowerCase(Locale.ROOT).replace('_', '-'),
                "title", title, "status", status, "detail", title,
                "instance", request.getRequestURI(), "code", code, "correlationId", UUID.randomUUID().toString()));
    }
}
