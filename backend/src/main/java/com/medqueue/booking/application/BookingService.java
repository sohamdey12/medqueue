package com.medqueue.booking.application;

import com.medqueue.audit.application.AuditWriter;
import com.medqueue.booking.infrastructure.BookingRepository;
import com.medqueue.identity.application.DirectoryPage;
import com.medqueue.identity.infrastructure.BrowserAccounts;
import com.medqueue.identity.infrastructure.ProvisioningRepository;
import com.medqueue.scheduling.application.ScheduleService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.*;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
@ConditionalOnWebApplication(type=ConditionalOnWebApplication.Type.SERVLET)
public class BookingService {
    private final BookingRepository bookings;
    private final BrowserAccounts accounts;
    private final ProvisioningRepository locks;
    private final AuditWriter audit;
    private final Clock clock;
    private final JsonMapper json;
    public BookingService(BookingRepository bookings,BrowserAccounts accounts,ProvisioningRepository locks,AuditWriter audit,Clock clock,JsonMapper json) {
        this.bookings=bookings;this.accounts=accounts;this.locks=locks;this.audit=audit;this.clock=clock;this.json=json;
    }
    private static ScheduleService.Rejected rejected(String code) { return new ScheduleService.Rejected(code); }
    private UUID patient(BrowserAccounts.CurrentAccount session) {
        if (session==null) throw rejected("AUTH_REQUIRED");
        var current=accounts.byId(session.id()).orElseThrow(()->rejected("AUTH_REQUIRED"));
        if (!current.active()||!current.passwordBacked()||current.authorizationVersion()!=session.authorizationVersion()||!current.kind().equals(session.kind())||!current.memberships().equals(session.memberships())) throw rejected("AUTH_REQUIRED");
        if (!current.kind().equals("PATIENT")) throw rejected("FORBIDDEN");
        return current.id();
    }
    static String hash(UUID session,int slot) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(("POST /api/v1/appointments\n"+session+":"+slot).getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public BookingRepository.Appointment book(BrowserAccounts.CurrentAccount session,UUID key,UUID target,int slot) {
        if (slot<1||slot>288) throw new IllegalArgumentException();
        // Coarse transaction lock is deliberately shared with schedule and identity mutations for the initial monolith.
        // A future throughput milestone can refine it to ordered per-session/slot locks after measurements.
        locks.lockPrivilegedIdentityWrites(); UUID actor=patient(session); String digest=hash(target,slot);
        var previous=bookings.receipt(actor,key);
        if (previous.isPresent()) {
            if (!previous.get().hash().equals(digest)) throw rejected("KEY_REUSED");
            return json.readValue(previous.get().body(),BookingRepository.Appointment.class);
        }
        var candidate=bookings.candidate(target,slot).orElseThrow(()->rejected("NOT_FOUND"));
        if (!candidate.eligible()) throw rejected("NOT_FOUND");
        var start=candidate.startsAt().toInstant(); var now=clock.instant();
        if (!start.isAfter(now)||start.isAfter(now.plus(Duration.ofDays(30)))) throw rejected("BOOKING_WINDOW");
        if (candidate.blocked()) throw rejected("SLOT_BLOCKED");
        if (candidate.taken()) throw rejected("SLOT_TAKEN");
        BookingRepository.Appointment result;
        try { result=bookings.create(actor,target,slot); }
        catch (DataIntegrityViolationException e) { if (ScheduleService.state(e,"23505")) throw rejected("SLOT_TAKEN"); throw e; }
        audit.recordProvisioning(actor,"PATIENT",result.hospitalId(),"BOOK_APPOINTMENT","APPOINTMENT",result.id(),null,"CONFIRMED",UUID.randomUUID());
        bookings.inbox(actor,result.id(),"BOOKED"); bookings.receipt(actor,key,digest,json.writeValueAsString(result));
        return result;
    }
    private BrowserAccounts.CurrentAccount receptionist(BrowserAccounts.CurrentAccount session,UUID hospital) {
        if (session==null) throw rejected("AUTH_REQUIRED");
        var a=accounts.byId(session.id()).orElseThrow(()->rejected("AUTH_REQUIRED"));
        if(!a.active()||!a.passwordBacked()||a.authorizationVersion()!=session.authorizationVersion()||!a.kind().equals(session.kind())||!a.memberships().equals(session.memberships())) throw rejected("AUTH_REQUIRED");
        if(!a.kind().equals("STAFF")||a.memberships().stream().noneMatch(m->m.hospitalId().equals(hospital)&&m.role().equals("RECEPTIONIST"))) throw rejected("NOT_FOUND");
        return a;
    }
    private BookingRepository.Candidate available(UUID session,int slot) {
        if(slot<1||slot>288) throw new IllegalArgumentException();
        var c=bookings.candidate(session,slot).orElseThrow(()->rejected("NOT_FOUND"));
        if(!c.eligible()) throw rejected("NOT_FOUND");
        var now=clock.instant();if(!c.startsAt().toInstant().isAfter(now)||c.startsAt().toInstant().isAfter(now.plus(Duration.ofDays(30)))) throw rejected("BOOKING_WINDOW");
        if(c.blocked()) throw rejected("SLOT_BLOCKED");if(c.taken()) throw rejected("SLOT_TAKEN");return c;
    }
    private String digest(String value) {try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    private Optional<BookingRepository.Appointment> replay(UUID actor,UUID key,String hash) {
        return bookings.receipt(actor,key).map(r->{if(!r.hash().equals(hash)) throw rejected("KEY_REUSED");return json.readValue(r.body(),BookingRepository.Appointment.class);});
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public BookingRepository.Appointment reschedule(BrowserAccounts.CurrentAccount session,UUID key,UUID old,UUID target,int slot) {
        locks.lockPrivilegedIdentityWrites();UUID actor=patient(session);String hash=digest("reschedule:"+old+":"+target+":"+slot);
        var replay=replay(actor,key,hash);if(replay.isPresent())return replay.get();
        var existing=bookings.own(actor,old).orElseThrow(()->rejected("NOT_FOUND"));
        if(!existing.status().equals("CONFIRMED")||bookings.checkedIn(old))throw rejected("INVALID_STATE");
        if(!OffsetDateTime.parse(existing.startsAt()).toInstant().isAfter(clock.instant()))throw rejected("CUTOFF_PASSED");
        var candidate=available(target,slot);if(!candidate.hospitalId().equals(existing.hospitalId()))throw rejected("NOT_FOUND");
        bookings.cancel(actor,old);var result=bookings.create(actor,target,slot,old);
        audit.recordProvisioning(actor,"PATIENT",existing.hospitalId(),"CANCEL_APPOINTMENT","APPOINTMENT",old,"CONFIRMED","CANCELLED",UUID.randomUUID());
        audit.recordProvisioning(actor,"PATIENT",result.hospitalId(),"BOOK_APPOINTMENT","APPOINTMENT",result.id(),null,"CONFIRMED",UUID.randomUUID());
        bookings.inbox(actor,old,"CANCELLED");bookings.inbox(actor,result.id(),"BOOKED");bookings.receipt(actor,key,hash,json.writeValueAsString(result));return result;
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public BookingRepository.Appointment deskBook(BrowserAccounts.CurrentAccount session,UUID hospital,UUID key,UUID patient,UUID target,int slot) {
        locks.lockPrivilegedIdentityWrites();var actor=receptionist(session,hospital);String hash=digest("desk:"+hospital+":"+patient+":"+target+":"+slot);
        var replay=replay(actor.id(),key,hash);if(replay.isPresent())return replay.get();
        var p=accounts.byId(patient).orElseThrow(()->rejected("NOT_FOUND"));if(!p.kind().equals("PATIENT")||!p.active()||!p.passwordBacked())throw rejected("NOT_FOUND");
        var c=bookings.candidate(target,slot).orElseThrow(()->rejected("NOT_FOUND"));if(!c.hospitalId().equals(hospital))throw rejected("NOT_FOUND");available(target,slot);
        var result=bookings.create(patient,target,slot);audit.recordProvisioning(actor.id(),"RECEPTIONIST",hospital,"BOOK_APPOINTMENT","APPOINTMENT",result.id(),null,"CONFIRMED",UUID.randomUUID());
        bookings.inbox(patient,result.id(),"BOOKED");bookings.receipt(actor.id(),key,hash,json.writeValueAsString(result));return result;
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public DirectoryPage<BookingRepository.Appointment> list(BrowserAccounts.CurrentAccount session,boolean upcoming,DirectoryPage.Request page) { return bookings.own(patient(session),upcoming,page); }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public BookingRepository.Appointment get(BrowserAccounts.CurrentAccount session,UUID id) { return bookings.own(patient(session),id).orElseThrow(()->rejected("NOT_FOUND")); }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public BookingRepository.Appointment cancel(BrowserAccounts.CurrentAccount session,UUID id) {
        locks.lockPrivilegedIdentityWrites(); UUID actor=patient(session);
        var existing=bookings.own(actor,id).orElseThrow(()->rejected("NOT_FOUND"));
        if (existing.status().equals("CANCELLED")) return existing;
        if (!existing.status().equals("CONFIRMED") || bookings.checkedIn(id)) throw rejected("INVALID_STATE");
        if (!OffsetDateTime.parse(existing.startsAt()).toInstant().isAfter(clock.instant())) throw rejected("CUTOFF_PASSED");
        var result=bookings.cancel(actor,id);
        audit.recordProvisioning(actor,"PATIENT",result.hospitalId(),"CANCEL_APPOINTMENT","APPOINTMENT",id,"CONFIRMED","CANCELLED",UUID.randomUUID());
        bookings.inbox(actor,id,"CANCELLED"); return result;
    }
}
