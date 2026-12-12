package com.medqueue.identity.web;

import com.medqueue.identity.application.DirectoryPage;
import com.medqueue.booking.application.BookingService;
import com.medqueue.identity.application.ProvisioningInput;
import com.medqueue.identity.infrastructure.BrowserAccounts;
import com.medqueue.scheduling.application.ScheduleInput;
import com.medqueue.scheduling.application.ScheduleService;
import java.io.IOException;
import java.util.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Transport adapter shares the existing session filter and sanitized Problem Details. */
@RestController
@RequestMapping("/api/v1")
@ConditionalOnWebApplication(type=ConditionalOnWebApplication.Type.SERVLET)
class SchedulingController {
    private static final JsonMapper JSON=JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final ScheduleService service;
    private final BrowserProblems problems;
    private final BookingService bookings;
    private final com.medqueue.queue.application.QueueService queue;
    SchedulingController(ScheduleService service,BookingService bookings,BrowserProblems problems,com.medqueue.queue.application.QueueService queue) { this.service=service; this.bookings=bookings; this.problems=problems; this.queue=queue; }
    @GetMapping("/doctors")
    Object findDoctors(HttpServletRequest req,HttpServletResponse res) throws IOException {
        return handle(req,res,()->{ query(req,Set.of("q","doctorId","page","size")); return service.findDoctors(req.getParameter("q"),optionalId(req,"doctorId"),page(req)); });
    }
    @GetMapping("/hospitals/{h}/departments")
    Object departments(@PathVariable("h") String h,HttpServletRequest req,HttpServletResponse res) throws IOException {
        return handle(req,res,()->{ query(req,Set.of("page","size")); return service.departments(id(h),page(req)); });
    }
    @GetMapping("/hospitals/{h}/doctors")
    Object doctors(@PathVariable("h") String h,HttpServletRequest req,HttpServletResponse res) throws IOException {
        return handle(req,res,()->{ query(req,Set.of("page","size","departmentId","specialty")); return service.doctors(id(h),optionalId(req,"departmentId"),req.getParameter("specialty"),page(req)); });
    }
    @GetMapping("/hospitals/{h}/doctors/{d}")
    Object doctor(@PathVariable("h") String h,@PathVariable("d") String d,HttpServletRequest req,HttpServletResponse res) throws IOException {
        return handle(req,res,()->{ query(req,Set.of()); return service.doctor(id(h),id(d)); });
    }
    @GetMapping("/hospitals/{h}/doctors/{d}/slots")
    Object slots(@PathVariable("h") String h,@PathVariable("d") String d,HttpServletRequest req,HttpServletResponse res) throws IOException {
        return handle(req,res,()->{ query(req,Set.of("from","to","page","size")); return service.slots(id(h),id(d),ScheduleInput.date(req.getParameter("from")),ScheduleInput.date(req.getParameter("to")),page(req)); });
    }
    @GetMapping("/hospitals/{h}/sessions")
    Object sessions(@PathVariable("h") String h,HttpServletRequest req,HttpServletResponse res) throws IOException {
        return handle(req,res,()->{ query(req,Set.of("date","doctorId","page","size")); return service.sessions(actor(req),id(h),optionalId(req,"doctorId"),ScheduleInput.date(req.getParameter("date")),page(req)); });
    }
    @PostMapping("/hospitals/{h}/departments")
    Object create(@PathVariable("h") String h,HttpServletRequest req,HttpServletResponse res) throws IOException {
        return handle(req,res,()->{ var b=body(req,Set.of("name")); var r=service.createDepartment(actor(req),id(h),string(b,"name")); res.setStatus(201); return r; });
    }
    // Create-only first increment; existing assignments are not overwritten.
    @PutMapping("/hospitals/{h}/doctors/{d}")
    Object assign(@PathVariable("h") String h,@PathVariable("d") String d,HttpServletRequest req,HttpServletResponse res) throws IOException {
        return handle(req,res,()->{ var b=body(req,Set.of("departmentId","specialty","defaultMinutes"),Set.of("qualifications")); var r=service.assign(actor(req),id(h),id(d),id(string(b,"departmentId")),string(b,"specialty"),integer(b,"defaultMinutes"),b.has("qualifications")?string(b,"qualifications"):null); res.setStatus(201); return r; });
    }
    @PutMapping("/hospitals/{h}/doctors/{d}/qualifications")
    Object qualifications(@PathVariable("h") String h,@PathVariable("d") String d,HttpServletRequest req,HttpServletResponse res) throws IOException {
        return handle(req,res,()->service.updateQualifications(actor(req),id(h),id(d),string(body(req,Set.of("qualifications")),"qualifications")));
    }
    @PostMapping("/hospitals/{h}/sessions")
    Object publish(@PathVariable("h") String h,HttpServletRequest req,HttpServletResponse res) throws IOException {
        return handle(req,res,()->{ var b=body(req,Set.of("doctorId","startsAt","endsAt","slotMinutes")); var r=service.publish(actor(req),id(h),id(string(b,"doctorId")),ScheduleInput.timestamp(string(b,"startsAt")),ScheduleInput.timestamp(string(b,"endsAt")),integer(b,"slotMinutes")); res.setStatus(201); return r; });
    }
    @PostMapping("/sessions/{s}/retire")
    Object retire(@PathVariable("s") String s,HttpServletRequest req,HttpServletResponse res) throws IOException {
        return handle(req,res,()->{ query(req,Set.of()); if (req.getInputStream().read()!=-1) throw new IllegalArgumentException(); service.retire(actor(req),id(s)); res.setStatus(204); return null; });
    }
    @PutMapping("/sessions/{s}/slots/{n}/block")
    Object block(@PathVariable("s") String s,@PathVariable("n") String n,HttpServletRequest req,HttpServletResponse res) throws IOException {
        return handle(req,res,()->{ var b=body(req,Set.of("blocked")); if (!b.path("blocked").isBoolean()) throw new IllegalArgumentException(); int slot=number(n,0); if (slot<1||slot>288) throw new IllegalArgumentException(); return service.block(actor(req),id(s),slot,b.path("blocked").asBoolean()); });
    }
    @PostMapping("/appointments")
    Object book(HttpServletRequest req,HttpServletResponse res) throws IOException {
        return handle(req,res,()->{ var keys=Collections.list(req.getHeaders("Idempotency-Key")); if (keys.size()!=1) throw new IllegalArgumentException(); var key=id(keys.getFirst());
            var b=body(req,Set.of("sessionId","slotNo")); var r=bookings.book(actor(req),key,id(string(b,"sessionId")),integer(b,"slotNo"));
            res.setStatus(201); res.setHeader("Location","/api/v1/appointments/"+r.id()); return r; });
    }
    @GetMapping("/appointments/me")
    Object myAppointments(HttpServletRequest req,HttpServletResponse res) throws IOException {
        return handle(req,res,()->{ query(req,Set.of("view","page","size")); String view=req.getParameter("view"); if (view==null) view="upcoming";
            if (!Set.of("upcoming","history").contains(view)) throw new IllegalArgumentException(); return bookings.list(actor(req),view.equals("upcoming"),page(req)); });
    }
    @GetMapping("/appointments/{a}")
    Object appointment(@PathVariable("a") String a,HttpServletRequest req,HttpServletResponse res) throws IOException {
        return handle(req,res,()->{ query(req,Set.of()); return bookings.get(actor(req),id(a)); });
    }
    @PostMapping("/appointments/{a}/cancel")
    Object cancel(@PathVariable("a") String a,HttpServletRequest req,HttpServletResponse res) throws IOException {
        return handle(req,res,()->{ query(req,Set.of()); if (req.getInputStream().read()!=-1) throw new IllegalArgumentException(); return bookings.cancel(actor(req),id(a)); });
    }
    private static UUID commandKey(HttpServletRequest req) {var keys=Collections.list(req.getHeaders("Idempotency-Key"));if(keys.size()!=1)throw new IllegalArgumentException();return id(keys.getFirst());}
    @PostMapping("/appointments/{a}/reschedule")
    Object reschedule(@PathVariable("a") String a,HttpServletRequest req,HttpServletResponse res) throws IOException {
        return handle(req,res,()->{var b=body(req,Set.of("sessionId","slotNo"));var r=bookings.reschedule(actor(req),commandKey(req),id(a),id(string(b,"sessionId")),integer(b,"slotNo"));res.setStatus(201);return r;});
    }
    @PostMapping("/hospitals/{h}/appointments")
    Object deskBook(@PathVariable("h") String h,HttpServletRequest req,HttpServletResponse res) throws IOException {
        return handle(req,res,()->{var b=body(req,Set.of("patientId","sessionId","slotNo"));var r=bookings.deskBook(actor(req),id(h),commandKey(req),id(string(b,"patientId")),id(string(b,"sessionId")),integer(b,"slotNo"));res.setStatus(201);return r;});
    }
    @GetMapping("/appointments/{a}/queue")
    Object ownQueue(@PathVariable("a") String a,HttpServletRequest req,HttpServletResponse res) throws IOException {
        return handle(req,res,()->{query(req,Set.of());return queue.mine(actor(req),id(a));});
    }
    @PostMapping("/appointments/{a}/check-in")
    Object checkIn(@PathVariable("a") String a,HttpServletRequest req,HttpServletResponse res) throws IOException {
        return handle(req,res,()->{query(req,Set.of());if(req.getInputStream().read()!=-1) throw new IllegalArgumentException();return queue.checkIn(actor(req),id(a));});
    }
    @GetMapping("/sessions/{s}/queue")
    Object queueList(@PathVariable("s") String s,HttpServletRequest req,HttpServletResponse res) throws IOException {
        return handle(req,res,()->{query(req,Set.of());return queue.list(actor(req),id(s));});
    }
    @PostMapping("/sessions/{s}/queue/{a}")
    Object queueAdvance(@PathVariable("s") String s,@PathVariable("a") String a,HttpServletRequest req,HttpServletResponse res) throws IOException {
        return handle(req,res,()->{var b=body(req,Set.of("action"));String action=string(b,"action");if(action.equals("absent")){queue.absent(actor(req),id(s),id(a));res.setStatus(204);return null;}return queue.advance(actor(req),id(s),id(a),action);});
    }
    private static UUID id(String raw) { return ProvisioningInput.uuid(raw); }
    private static UUID optionalId(HttpServletRequest req,String key) { var raw=req.getParameter(key); return raw==null?null:id(raw); }
    private static BrowserAccounts.CurrentAccount actor(HttpServletRequest req) { return (BrowserAccounts.CurrentAccount)req.getAttribute(BrowserSessionFilter.ACCOUNT); }
    private static void query(HttpServletRequest req,Set<String> allowed) { req.getParameterMap().forEach((k,v)->{ if (!allowed.contains(k)||v.length!=1) throw new IllegalArgumentException(); }); }
    private static DirectoryPage.Request page(HttpServletRequest req) { return new DirectoryPage.Request(number(req.getParameter("page"),0),number(req.getParameter("size"),20)); }
    private static int number(String raw,int fallback) { if (raw==null) return fallback; if (!raw.matches("[0-9]{1,10}")) throw new IllegalArgumentException(); return Integer.parseInt(raw); }
    private static String string(JsonNode b,String k) { if (!b.path(k).isTextual()) throw new IllegalArgumentException(); return b.path(k).asText(); }
    private static int integer(JsonNode b,String k) { var v=b.path(k); if (!v.isIntegralNumber()||!v.canConvertToInt()) throw new IllegalArgumentException(); return v.asInt(); }
    private static final class UnsupportedType extends RuntimeException {}
    private static JsonNode body(HttpServletRequest req,Set<String> keys) throws IOException {
        return body(req,keys,Set.of());
    }
    private static JsonNode body(HttpServletRequest req,Set<String> keys,Set<String> optional) throws IOException {
        query(req,Set.of());
        try { if (req.getContentType()==null) throw new UnsupportedType(); var t=MediaType.parseMediaType(req.getContentType()); if (!"application".equalsIgnoreCase(t.getType())||!"json".equalsIgnoreCase(t.getSubtype())) throw new UnsupportedType(); }
        catch (IllegalArgumentException e) { throw new UnsupportedType(); }
        byte[] bytes=req.getInputStream().readNBytes(4097);
        try { if (bytes.length>4096) throw new IllegalArgumentException(); var n=JSON.readTree(bytes); if (n==null||!n.isObject()||n.size()!=keys.size()+optional.stream().filter(n::has).count()||keys.stream().anyMatch(k->!n.has(k))) throw new IllegalArgumentException(); return n; }
        catch (RuntimeException e) { throw new IllegalArgumentException(); }
        finally { Arrays.fill(bytes,(byte)0); }
    }
    @FunctionalInterface private interface Work { Object run() throws IOException; }
    private Object handle(HttpServletRequest req,HttpServletResponse res,Work work) throws IOException {
        try { return work.run(); }
        catch (ScheduleService.Rejected e) {
            int status=switch(e.code()) { case "AUTH_REQUIRED"->401; case "FORBIDDEN"->403; case "NOT_FOUND"->404; case "VALIDATION_FAILED"->400; case "NAME_IN_USE","ASSIGNMENT_EXISTS","SESSION_OVERLAP","INVALID_STATE","UNRESOLVED_VISITS","SLOT_IN_USE","KEY_REUSED","BOOKING_WINDOW","SLOT_BLOCKED","SLOT_TAKEN","CUTOFF_PASSED"->409; default->503; };
            String title=switch(e.code()) { case "AUTH_REQUIRED"->"Authentication required."; case "FORBIDDEN"->"Access denied."; case "NOT_FOUND"->"Resource not found."; case "NAME_IN_USE"->"Department name already in use."; case "ASSIGNMENT_EXISTS"->"Doctor assignment already exists."; case "SESSION_OVERLAP"->"Doctor has an overlapping session."; case "INVALID_STATE"->"Session is no longer editable."; case "UNRESOLVED_VISITS"->"Resolve confirmed visits first."; case "SLOT_IN_USE"->"The slot has a confirmed appointment."; case "KEY_REUSED"->"Request key already used for a different booking."; case "BOOKING_WINDOW"->"The slot is outside the booking window."; case "SLOT_BLOCKED"->"The slot is blocked."; case "SLOT_TAKEN"->"The slot is already booked."; case "CUTOFF_PASSED"->"The appointment has already started."; case "VALIDATION_FAILED"->"Invalid schedule input."; default->"Scheduling service unavailable."; };
            problems.write(req,res,status,e.code(),title);
        } catch (UnsupportedType e) { problems.write(req,res,415,"UNSUPPORTED_MEDIA_TYPE","JSON required."); }
        catch (IllegalArgumentException e) { problems.write(req,res,400,"VALIDATION_FAILED","Invalid scheduling input."); }
        catch (DataAccessException|TransactionException e) { problems.write(req,res,503,"TEMPORARILY_UNAVAILABLE","Scheduling service unavailable."); }
        return null;
    }
}
