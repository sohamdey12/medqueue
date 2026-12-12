package com.medqueue.identity.web;

import com.medqueue.identity.application.LoginLimiter;
import com.medqueue.identity.application.ProfileCommands;
import com.medqueue.identity.application.ProfileInput;
import com.medqueue.identity.infrastructure.BrowserAccounts;
import java.io.IOException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.Instant;
import jakarta.servlet.http.HttpSession;
import com.medqueue.identity.infrastructure.ProfileAccounts;
import com.medqueue.identity.infrastructure.VerifyDelivery;
import org.springframework.web.bind.annotation.GetMapping;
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

    ProfileController(ProfileCommands commands, BrowserProblems problems, Clock clock, VerifyDelivery delivery) {
        this.delivery=delivery; this.clock=clock; this.sends=new LoginLimiter(clock,4096);
        this.commands = commands;
        this.problems = problems;
        this.registrations = new LoginLimiter(clock, 4096);
    }

    private final Clock clock;
    private final VerifyDelivery delivery;
    private final LoginLimiter sends;
    private static final String FLOW=ProfileController.class.getName()+".verification";
    private record Challenge(String purpose,String channel,String destination,String sid,Instant expires,
                             ProfileAccounts.Recovery recovery,java.util.UUID owner,int attempts,boolean approved) {
        Challenge checked(boolean ok) { return new Challenge(purpose,channel,destination,sid,expires,recovery,owner,attempts+1,ok); }
    }
    private static String phone(String raw) {
        if (!raw.matches("[+][1-9][0-9]{7,14}")) throw new IllegalArgumentException();
        return raw;
    }
    private static BrowserAccounts.CurrentAccount account(HttpServletRequest req) {
        return (BrowserAccounts.CurrentAccount)req.getAttribute(BrowserSessionFilter.ACCOUNT);
    }
    private ProfileAccounts.Details details(JsonNode input,boolean phoneVerified) {
        String number=phone(input.path("phone").asText());
        String address=input.path("address").asText().strip(), gender=ProfileInput.displayName(input.path("gender").asText());
        if (address.isBlank() || address.length()>240 || address.chars().anyMatch(Character::isISOControl) || gender.length()>40) throw new IllegalArgumentException();
        LocalDate birth;
        try { birth=LocalDate.parse(input.path("birthDate").asText()); }
        catch (java.time.DateTimeException e) { throw new IllegalArgumentException(); }
        LocalDate today=LocalDate.now(clock);
        if (birth.isAfter(today) || birth.isBefore(today.minusYears(130))) throw new IllegalArgumentException();
        return new ProfileAccounts.Details(number,address,gender,birth,phoneVerified);
    }
    @PostMapping("/me/contact")
    void enrollContact(HttpServletRequest req,HttpServletResponse res) throws IOException {
        try {
            var actor=account(req);
            if (actor==null || !actor.kind().equals("PATIENT")) { problems.write(req,res,403,"FORBIDDEN","Patient access required."); return; }
            var input=read(req,Set.of("phone","address","gender","birthDate","password"));
            if (!registrations.allow(actor.email(),req.getRemoteAddr())) { problems.write(req,res,429,"RATE_LIMITED","Try again later.");return; }
            commands.enrollContact(actor,input.path("password").asText(),details(input,false));
            res.setStatus(204);
        } catch (UnsupportedType e) { problems.write(req,res,415,"UNSUPPORTED_MEDIA_TYPE","JSON required."); }
          catch (ProfileCommands.AuthenticationRequired e) { problems.write(req,res,403,"FORBIDDEN","Check your current password."); }
          catch (ProfileCommands.AccountUnavailable e) { problems.write(req,res,409,"ACCOUNT_UNAVAILABLE","Details already present."); }
          catch (IllegalArgumentException e) { problems.write(req,res,400,"VALIDATION_FAILED","Invalid contact details."); }
          catch (DataAccessException | TransactionException e) { problems.write(req,res,503,"TEMPORARILY_UNAVAILABLE","Identity service unavailable."); }
    }
    @GetMapping("/me/contact")
    Object contact(HttpServletRequest req,HttpServletResponse res) throws IOException {
        var actor=account(req);
        if (actor==null || !"PATIENT".equals(actor.kind())) { problems.write(req,res,403,"FORBIDDEN","Patient access required."); return null; }
        return java.util.Map.of("details",java.util.Optional.ofNullable(commands.details(actor.id())));
    }
    @PostMapping("/auth/verification")
    void start(HttpServletRequest req,HttpServletResponse res) throws IOException {
        try {
            var body=read(req,Set.of("purpose","channel","destination"));
            String purpose=body.path("purpose").asText(), channel=body.path("channel").asText();
            if (!Set.of("register","recover","phone").contains(purpose) || !Set.of("email","sms").contains(channel)
                    || (!purpose.equals("register") && !channel.equals("sms"))) throw new IllegalArgumentException();
            String to=channel.equals("sms") ? phone(body.path("destination").asText()) : ProfileInput.email(body.path("destination").asText());
            var session=req.getSession();
            synchronized (session) {
                session.removeAttribute(FLOW);
                if (!sends.allow(to,req.getRemoteAddr())) { problems.write(req,res,429,"RATE_LIMITED","Try again later."); return; }
                var actor=account(req);
                if (purpose.equals("phone") && (actor==null || !"PATIENT".equals(actor.kind()) || commands.details(actor.id())==null
                    || !commands.details(actor.id()).phone().equals(to))) throw new IllegalArgumentException();
                var recovery=purpose.equals("recover") ? commands.recovery(to) : null;
                String sid=purpose.equals("recover") && recovery==null ? null : delivery.send(to,channel);
                session.setAttribute(FLOW,new Challenge(purpose,channel,to,sid,clock.instant().plusSeconds(600),
                    recovery,actor==null?null:actor.id(),0,false));
                res.setStatus(204);
            }
        } catch (UnsupportedType e) { problems.write(req,res,415,"UNSUPPORTED_MEDIA_TYPE","JSON required."); }
          catch (IllegalArgumentException e) { problems.write(req,res,400,"VALIDATION_FAILED","Invalid verification request."); }
          catch (VerifyDelivery.Unavailable | DataAccessException e) { problems.write(req,res,503,"TEMPORARILY_UNAVAILABLE","Verification unavailable."); }
    }
    private Challenge challenge(HttpSession session) {
        if (!(session.getAttribute(FLOW) instanceof Challenge c) || !clock.instant().isBefore(c.expires()) || c.attempts()>5)
            throw new IllegalArgumentException();
        return c;
    }
    @PostMapping("/auth/verification/check")
    void check(HttpServletRequest req,HttpServletResponse res) throws IOException {
        try {
            String code=read(req,Set.of("code")).path("code").asText();
            if (!code.matches("[0-9]{4,10}")) throw new IllegalArgumentException();
            var session=req.getSession();
            synchronized (session) {
                var c=challenge(session);
                if (c.approved() || c.attempts()>=5) throw new IllegalArgumentException();
                session.setAttribute(FLOW,c.checked(false));
                if (c.sid()==null || !delivery.approve(c.sid(),code)) throw new IllegalArgumentException();
                if (c.purpose().equals("phone")) {
                    var actor=account(req);
                    if (actor==null || !actor.id().equals(c.owner())) throw new IllegalArgumentException();
                    session.removeAttribute(FLOW);
                    commands.verifyPhone(actor.id(),c.destination());
                } else session.setAttribute(FLOW,c.checked(true));
                res.setStatus(204);
            }
        } catch (UnsupportedType e) { problems.write(req,res,415,"UNSUPPORTED_MEDIA_TYPE","JSON required."); }
          catch (IllegalArgumentException e) { problems.write(req,res,400,"INVALID_CODE","Incorrect or expired code."); }
          catch (org.springframework.dao.DuplicateKeyException e) { problems.write(req,res,409,"ACCOUNT_UNAVAILABLE","Phone unavailable."); }
          catch (VerifyDelivery.Unavailable | DataAccessException e) { problems.write(req,res,503,"TEMPORARILY_UNAVAILABLE","Verification unavailable."); }
    }
    @PostMapping("/auth/reset")
    void reset(HttpServletRequest req,HttpServletResponse res) throws IOException {
        try {
            String password=read(req,Set.of("password")).path("password").asText();
            ProfileInput.password(password);
            var session=req.getSession();
            synchronized (session) {
                var c=challenge(session);
                if (!c.approved() || !c.purpose().equals("recover")) throw new IllegalArgumentException();
                commands.reset(c.recovery(),c.destination(),password);
                session.removeAttribute(FLOW);
                res.setStatus(204);
            }
        } catch (UnsupportedType e) { problems.write(req,res,415,"UNSUPPORTED_MEDIA_TYPE","JSON required."); }
          catch (IllegalArgumentException e) { problems.write(req,res,400,"VALIDATION_FAILED","Invalid reset request."); }
          catch (DataAccessException e) { problems.write(req,res,503,"TEMPORARILY_UNAVAILABLE","Recovery unavailable."); }
    }

    @PostMapping("/auth/register")
    Object register(HttpServletRequest request, HttpServletResponse response) throws IOException {
        try {
            var input = read(request, Set.of("email", "displayName", "password","phone","address","gender","birthDate"));
            String email = ProfileInput.email(input.path("email").asText());
            String name = ProfileInput.displayName(input.path("displayName").asText());
            String password = input.path("password").asText();
            ProfileInput.password(password);
            if (!registrations.allow(email, request.getRemoteAddr())) {
                problems.write(request, response, 429, "RATE_LIMITED", "Too many registration attempts.");
                return null;
            }
            ProfileCommands.Profile profile;
            var session=request.getSession();
            synchronized (session) {
                var c=challenge(session);
                var details=details(input,c.channel().equals("sms"));
                if (!c.approved() || !c.purpose().equals("register") || !c.destination().equals(c.channel().equals("sms")?details.phone():email))
                    throw new IllegalArgumentException();
                profile=commands.registerPatient(email,name,password,details);
                session.removeAttribute(FLOW);
            }
            // The new account is not authenticated automatically. /me is accessible after its own login.
            response.setStatus(201);
            response.setHeader("Location", "/api/v1/me");
            return profile;
        } catch (ProfileCommands.AccountUnavailable | org.springframework.dao.DuplicateKeyException conflict) {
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
