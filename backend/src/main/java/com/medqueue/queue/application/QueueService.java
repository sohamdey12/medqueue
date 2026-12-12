package com.medqueue.queue.application;

import com.medqueue.identity.infrastructure.BrowserAccounts;
import com.medqueue.identity.infrastructure.ProvisioningRepository;
import com.medqueue.scheduling.application.ScheduleService;
import java.time.*;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
@ConditionalOnWebApplication(type=ConditionalOnWebApplication.Type.SERVLET)
public class QueueService {
    public record Visit(UUID id,UUID sessionId,UUID patientId,UUID hospitalId,UUID doctorId,String status,Instant start,Instant end) {}
    public record Entry(UUID appointmentId,int token,String state,int ahead,int estimatedMinutes) {}
    public record QueueView(UUID sessionId,List<Entry> entries,List<UUID> uncheckedIn,String appointmentStatus) {}
    private record Scope(UUID hospital,UUID doctor,String state,Instant start,Instant end) {}
    private final JdbcTemplate jdbc;
    private final BrowserAccounts accounts;
    private final ProvisioningRepository locks;
    private final Clock clock;
    public QueueService(JdbcTemplate jdbc,BrowserAccounts accounts,ProvisioningRepository locks,Clock clock) {this.jdbc=jdbc;this.accounts=accounts;this.locks=locks;this.clock=clock;}
    private static ScheduleService.Rejected reject(String code){return new ScheduleService.Rejected(code);}
    private BrowserAccounts.CurrentAccount current(BrowserAccounts.CurrentAccount session){
        if(session==null) throw reject("AUTH_REQUIRED");
        var a=accounts.byId(session.id()).orElseThrow(()->reject("AUTH_REQUIRED"));
        if(!a.active()||!a.passwordBacked()||a.authorizationVersion()!=session.authorizationVersion()||!a.kind().equals(session.kind())||!a.memberships().equals(session.memberships())) throw reject("AUTH_REQUIRED");
        return a;
    }
    private static boolean role(BrowserAccounts.CurrentAccount a,UUID h,String r){return a.kind().equals("STAFF")&&a.memberships().stream().anyMatch(m->m.hospitalId().equals(h)&&m.role().equals(r));}
    private Visit visit(UUID id){return jdbc.query("SELECT a.id,a.session_id,a.patient_id,s.hospital_id,s.doctor_id,a.status,s.starts_at+(a.slot_no-1)*s.slot_minutes*interval '1 minute',s.ends_at FROM appointment a JOIN consultation_session s ON s.id=a.session_id WHERE a.id=?",(r,n)->new Visit(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getObject(3,UUID.class),r.getObject(4,UUID.class),r.getObject(5,UUID.class),r.getString(6),r.getObject(7,OffsetDateTime.class).toInstant(),r.getObject(8,OffsetDateTime.class).toInstant()),id).stream().findFirst().orElseThrow(()->reject("NOT_FOUND"));}
    private Scope scope(UUID id){return jdbc.query("SELECT hospital_id,doctor_id,queue_state,starts_at,ends_at FROM consultation_session WHERE id=?",(r,n)->new Scope(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getString(3),r.getObject(4,OffsetDateTime.class).toInstant(),r.getObject(5,OffsetDateTime.class).toInstant()),id).stream().findFirst().orElseThrow(()->reject("NOT_FOUND"));}
    private static void doctor(BrowserAccounts.CurrentAccount a,Scope s){if(!a.id().equals(s.doctor)||!role(a,s.hospital,"DOCTOR")) throw reject("NOT_FOUND");}
    private static void owner(BrowserAccounts.CurrentAccount a,Visit v){if(!a.kind().equals("PATIENT")||!a.id().equals(v.patientId)) throw reject("NOT_FOUND");}
    // No patient identity or other queue entries appear in a patient response.
    private static final String ENTRY="SELECT q.appointment_id,q.token,q.state,CASE WHEN q.state='WAITING' THEN (SELECT count(*) FROM queue_entry x WHERE x.session_id=q.session_id AND (x.state IN ('CALLED','CONSULTING') OR (x.state='WAITING' AND x.token<q.token))) ELSE 0 END AS ahead,s.slot_minutes FROM queue_entry q JOIN consultation_session s ON s.id=q.session_id ";
    private List<Entry> entries(String filter,UUID id){return jdbc.query(ENTRY+filter,(r,n)->new Entry(r.getObject(1,UUID.class),r.getInt(2),r.getString(3),r.getInt(4),r.getInt(4)*r.getInt(5)),id);}
    private Entry entry(UUID id){return entries("WHERE q.appointment_id=?",id).stream().findFirst().orElseThrow(()->reject("NOT_FOUND"));}
    private void event(UUID id,UUID actor,String role,String state){jdbc.update("INSERT INTO queue_event(id,appointment_id,actor_id,actor_role,state) VALUES (?,?,?,?,?)",UUID.randomUUID(),id,actor,role,state);}
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public QueueView mine(BrowserAccounts.CurrentAccount session,UUID id){var a=current(session);var v=visit(id);owner(a,v);return new QueueView(v.sessionId,entries("WHERE q.appointment_id=?",id),List.of(),v.status);}
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public QueueView list(BrowserAccounts.CurrentAccount session,UUID id){var a=current(session);var s=scope(id);doctor(a,s);return new QueueView(id,entries("WHERE q.session_id=? ORDER BY q.token",id),s.state.equals("OPEN")&&!clock.instant().isBefore(s.end)?jdbc.queryForList("SELECT a.id FROM appointment a WHERE a.session_id=? AND a.status='CONFIRMED' AND NOT EXISTS(SELECT FROM queue_entry q WHERE q.appointment_id=a.id) ORDER BY a.slot_no",UUID.class,id):List.of(),null);}
    @Transactional
    public Entry checkIn(BrowserAccounts.CurrentAccount session,UUID id){
        locks.lockPrivilegedIdentityWrites();var a=current(session);var v=visit(id);String actorRole;
        if(a.kind().equals("PATIENT")){owner(a,v);actorRole="PATIENT";}else if(role(a,v.hospitalId,"RECEPTIONIST")) actorRole="RECEPTIONIST";else throw reject("NOT_FOUND");
        var existing=entries("WHERE q.appointment_id=?",id);if(!existing.isEmpty()) return existing.getFirst();
        var now=clock.instant();if(!v.status.equals("CONFIRMED")||now.isBefore(v.start.minus(Duration.ofMinutes(30)))||!now.isBefore(v.end)||!scope(v.sessionId).state.equals("OPEN")) throw reject("INVALID_STATE");
        int token=Objects.requireNonNull(jdbc.queryForObject("SELECT coalesce(max(token),0)+1 FROM queue_entry WHERE session_id=?",Integer.class,v.sessionId));
        jdbc.update("INSERT INTO queue_entry(appointment_id,session_id,token) VALUES (?,?,?)",id,v.sessionId,token);event(id,a.id(),actorRole,"WAITING");return entry(id);
    }
    @Transactional
    public void absent(BrowserAccounts.CurrentAccount session,UUID sid,UUID id){
        locks.lockPrivilegedIdentityWrites();var a=current(session);var s=scope(sid);doctor(a,s);
        var v=visit(id);if(!v.sessionId.equals(sid)) throw reject("NOT_FOUND");
        if(!entries("WHERE q.appointment_id=?",id).isEmpty()) throw reject("INVALID_STATE");
        if(v.status.equals("NO_SHOW")) return;
        if(!s.state.equals("OPEN")||clock.instant().isBefore(s.end)||!v.status.equals("CONFIRMED")) throw reject("INVALID_STATE");
        jdbc.update("UPDATE appointment SET status='NO_SHOW',updated_at=now() WHERE id=?",id);
        event(id,a.id(),"DOCTOR","NO_SHOW");
    }
    @Transactional
    public Entry advance(BrowserAccounts.CurrentAccount session,UUID sid,UUID id,String action){
        locks.lockPrivilegedIdentityWrites();var a=current(session);var s=scope(sid);doctor(a,s);
        if(!s.state.equals("OPEN")||clock.instant().isBefore(s.start)) throw reject("INVALID_STATE");
        var v=visit(id);if(!v.sessionId.equals(sid)) throw reject("NOT_FOUND");var old=entry(id);
        String next=switch(action){case "call"->"CALLED";case "start"->"CONSULTING";case "complete"->"COMPLETED";case "no-show"->"NO_SHOW";default->throw new IllegalArgumentException();};
        if(old.state.equals(next)) return old;
        boolean valid=switch(action){case "call"->old.state.equals("WAITING")&&old.ahead==0;case "start","no-show"->old.state.equals("CALLED");case "complete"->old.state.equals("CONSULTING");default->false;};
        if(!valid||!v.status.equals("CONFIRMED")) throw reject("INVALID_STATE");
        jdbc.update("UPDATE queue_entry SET state=? WHERE appointment_id=?",next,id);
        if(next.equals("COMPLETED")||next.equals("NO_SHOW")) jdbc.update("UPDATE appointment SET status=?,updated_at=now() WHERE id=?",next,id);
        event(id,a.id(),"DOCTOR",next);return entry(id);
    }
}
