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
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public DirectoryPage<BookingRepository.Appointment> list(BrowserAccounts.CurrentAccount session,boolean upcoming,DirectoryPage.Request page) { return bookings.own(patient(session),upcoming,page); }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public BookingRepository.Appointment get(BrowserAccounts.CurrentAccount session,UUID id) { return bookings.own(patient(session),id).orElseThrow(()->rejected("NOT_FOUND")); }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public BookingRepository.Appointment cancel(BrowserAccounts.CurrentAccount session,UUID id) {
        locks.lockPrivilegedIdentityWrites(); UUID actor=patient(session);
        var existing=bookings.own(actor,id).orElseThrow(()->rejected("NOT_FOUND"));
        if (existing.status().equals("CANCELLED")) return existing;
        if (!OffsetDateTime.parse(existing.startsAt()).toInstant().isAfter(clock.instant())) throw rejected("CUTOFF_PASSED");
        var result=bookings.cancel(actor,id);
        audit.recordProvisioning(actor,"PATIENT",result.hospitalId(),"CANCEL_APPOINTMENT","APPOINTMENT",id,"CONFIRMED","CANCELLED",UUID.randomUUID());
        bookings.inbox(actor,id,"CANCELLED"); return result;
    }
}
