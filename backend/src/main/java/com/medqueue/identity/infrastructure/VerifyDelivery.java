package com.medqueue.identity.infrastructure;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Verify delivers SMS directly and email through its configured SendGrid integration. */
@Component
public class VerifyDelivery {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(VerifyDelivery.class);
    public static final class Unavailable extends RuntimeException {}
    private final Environment env;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    private final JsonMapper json = JsonMapper.builder().build();
    public VerifyDelivery(Environment env) { this.env=env; }

    public String send(String destination,String channel) {
        JsonNode response=post("Verifications","To="+encode(destination)+"&Channel="+channel);
        String sid=response.path("sid").asText();
        if (!sid.matches("VE[0-9a-fA-F]{32}") || !"pending".equals(response.path("status").asText())) throw new Unavailable();
        return sid;
    }
    public boolean approve(String sid,String code) {
        JsonNode response=post("VerificationCheck","VerificationSid="+encode(sid)+"&Code="+encode(code));
        return sid.equals(response.path("sid").asText()) && "approved".equals(response.path("status").asText());
    }
    private static String encode(String value) { return URLEncoder.encode(value,StandardCharsets.UTF_8); }
    private JsonNode post(String action,String form) {
        String base="https://verify.twilio.com";
        String account=env.getProperty("TWILIO_ACCOUNT_SID","");
        String service=env.getProperty("TWILIO_VERIFY_SERVICE_SID","");
        String token=env.getProperty("TWILIO_AUTH_TOKEN","");
        if (env.acceptsProfiles(Profiles.of("local-browser")) && "true".equals(env.getProperty("MEDQUEUE_VERIFY_FIXTURE"))) {
            base="http://verify-fixture:8099";
            account="AC"+"0".repeat(32); service="VA"+"0".repeat(32); token="fixture";

        }
        if (!account.matches("AC[0-9a-fA-F]{32}") || !service.matches("VA[0-9a-fA-F]{32}") || token.isBlank()) throw new Unavailable();
        var request=HttpRequest.newBuilder(URI.create(base+"/v2/Services/"+service+"/"+action))
            .timeout(Duration.ofSeconds(8)).header("Content-Type","application/x-www-form-urlencoded")
            .header("Authorization","Basic "+Base64.getEncoder().encodeToString((account+":"+token).getBytes(StandardCharsets.UTF_8)))
            .POST(HttpRequest.BodyPublishers.ofString(form)).build();
        try {
            var reply=client.send(request,HttpResponse.BodyHandlers.ofString());
            if (action.equals("VerificationCheck") && (reply.statusCode()==404 || reply.statusCode()==400)) return json.createObjectNode();
            if (reply.statusCode()/100!=2) {
                // Provider messages can contain destinations. Record only numeric diagnostics.
                int code = json.readTree(reply.body()).path("code").asInt(0);
                log.warn("Verify {} rejected: HTTP {}, provider code {}", action, reply.statusCode(), code);
                throw new Unavailable();
            }
            return json.readTree(reply.body());
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new Unavailable(); }
          catch (IOException | tools.jackson.core.JacksonException e) {
            log.warn("Verify {} failed: {}", action, e.getClass().getSimpleName());
            throw new Unavailable();
        }
    }
}
