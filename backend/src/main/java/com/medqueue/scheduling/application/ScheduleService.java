package com.medqueue.scheduling.application;

import com.medqueue.audit.application.AuditWriter;
import com.medqueue.identity.application.DirectoryPage;
import com.medqueue.identity.infrastructure.BrowserAccounts;
import com.medqueue.identity.infrastructure.ProvisioningRepository;
import com.medqueue.scheduling.infrastructure.ScheduleRepository;
import java.time.*;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnWebApplication(type=ConditionalOnWebApplication.Type.SERVLET)
public class ScheduleService {
    public static final class Rejected extends RuntimeException {
        private final String code;
        public Rejected(String code) { super(code); this.code=code; }
        public String code() { return code; }
    }
    private final ScheduleRepository schedules;
    private final BrowserAccounts accounts;
    private final ProvisioningRepository identityWrites;
    private final AuditWriter audit;
    private final Clock clock;
    public ScheduleService(ScheduleRepository schedules,BrowserAccounts accounts,ProvisioningRepository identityWrites,AuditWriter audit,Clock clock) {
        this.schedules=schedules; this.accounts=accounts; this.identityWrites=identityWrites; this.audit=audit; this.clock=clock;
    }
    private static Rejected denied(String code) { return new Rejected(code); }
    private ZoneId zone(UUID h) { return ZoneId.of(schedules.zone(h).orElseThrow(()->denied("NOT_FOUND"))); }
    private BrowserAccounts.CurrentAccount current(BrowserAccounts.CurrentAccount session) {
        if (session==null) throw denied("AUTH_REQUIRED");
        var actor=accounts.byId(session.id()).orElseThrow(()->denied("AUTH_REQUIRED"));
        if (!actor.active() || !actor.passwordBacked() || !actor.kind().equals(session.kind())
                || actor.authorizationVersion()!=session.authorizationVersion() || !actor.memberships().equals(session.memberships())) throw denied("AUTH_REQUIRED");
        if (!actor.kind().equals("STAFF")) throw denied("FORBIDDEN");
        return actor;
    }
    private static boolean role(BrowserAccounts.CurrentAccount actor,UUID h,String role) {
        return actor.memberships().stream().anyMatch(m->m.hospitalId().equals(h)&&m.role().equals(role));
    }
    private static String manager(BrowserAccounts.CurrentAccount actor,UUID h,UUID doctor) {
        if (role(actor,h,"HOSPITAL_ADMIN")) return "HOSPITAL_ADMIN";
        if (actor.id().equals(doctor)&&role(actor,h,"DOCTOR")) return "DOCTOR";
        if (actor.memberships().stream().noneMatch(m->m.role().equals("HOSPITAL_ADMIN")||m.role().equals("DOCTOR"))) throw denied("FORBIDDEN");
        throw denied("NOT_FOUND");
    }
    private static void admin(BrowserAccounts.CurrentAccount actor,UUID h) {
        if (!role(actor,h,"HOSPITAL_ADMIN")) throw denied(actor.memberships().stream().anyMatch(m->m.role().equals("HOSPITAL_ADMIN"))?"NOT_FOUND":"FORBIDDEN");
    }
    private void audit(BrowserAccounts.CurrentAccount actor,String role,UUID h,String action,String type,UUID id,String before,String after) {
        audit.recordProvisioning(actor.id(),role,h,action,type,id,before,after,UUID.randomUUID());
    }
    public static boolean state(Throwable e,String sqlState) {
        for (Throwable t=e;t!=null;t=t.getCause()) if (t instanceof java.sql.SQLException sql && sqlState.equals(sql.getSQLState())) return true;
        return false;
    }
    private static OffsetDateTime midnight(LocalDate date,ZoneId zone) { return date.atStartOfDay(zone).toOffsetDateTime(); }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public DirectoryPage<ScheduleRepository.DirectoryDoctor> findDoctors(String search, UUID doctor, DirectoryPage.Request page) {
        String term = search == null ? "" : search.strip();
        if (term.length() > 100) throw new IllegalArgumentException();
        return schedules.findDoctors(term, doctor, page);
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public DirectoryPage<ScheduleRepository.Department> departments(UUID h,DirectoryPage.Request p) { zone(h); return schedules.departments(h,p); }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public DirectoryPage<ScheduleRepository.Doctor> doctors(UUID h,UUID dep,String specialty,DirectoryPage.Request p) {
        zone(h); return schedules.doctors(h,dep,specialty==null?null:ScheduleInput.name(specialty),p);
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public ScheduleRepository.Doctor doctor(UUID h,UUID d) { return schedules.doctor(h,d).orElseThrow(()->denied("NOT_FOUND")); }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public DirectoryPage<ScheduleRepository.Slot> slots(UUID h,UUID d,LocalDate from,LocalDate to,DirectoryPage.Request p) {
        var z=zone(h); doctor(h,d);
        if (to.isBefore(from)||java.time.temporal.ChronoUnit.DAYS.between(from,to)>29) throw new IllegalArgumentException();
        return schedules.slots(h,d,midnight(from,z),midnight(to.plusDays(1),z),p);
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public DirectoryPage<ScheduleRepository.Session> sessions(BrowserAccounts.CurrentAccount session,UUID h,UUID d,LocalDate date,DirectoryPage.Request p) {
        var actor=current(session);
        boolean localAll=role(actor,h,"HOSPITAL_ADMIN")||role(actor,h,"RECEPTIONIST")||role(actor,h,"CLINICAL_STAFF");
        if (!localAll) {
            if (actor.memberships().isEmpty()) throw denied("FORBIDDEN");
            if (!role(actor,h,"DOCTOR") || d!=null&&!d.equals(actor.id())) throw denied("NOT_FOUND");
            d=actor.id();
        }
        var z=zone(h); return schedules.sessions(h,d,midnight(date,z),midnight(date.plusDays(1),z),p);
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public ScheduleRepository.Department createDepartment(BrowserAccounts.CurrentAccount session,UUID h,String name) {
        identityWrites.lockPrivilegedIdentityWrites(); var actor=current(session); admin(actor,h); zone(h);
        try { var result=schedules.createDepartment(h,ScheduleInput.name(name)); audit(actor,"HOSPITAL_ADMIN",h,"CREATE_DEPARTMENT","DEPARTMENT",result.id(),null,"ACTIVE"); return result; }
        catch (DataIntegrityViolationException e) { if (state(e,"23505")) throw denied("NAME_IN_USE"); throw e; }
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public ScheduleRepository.Doctor updateQualifications(BrowserAccounts.CurrentAccount session, UUID h, UUID d,String qualifications) {
        identityWrites.lockPrivilegedIdentityWrites(); var actor=current(session); admin(actor,h); doctor(h,d);
        if (!schedules.updateQualifications(h,d,ScheduleInput.name(qualifications))) throw denied("NOT_FOUND");
        audit(actor,"HOSPITAL_ADMIN",h,"UPDATE_QUALIFICATIONS","DOCTOR_ASSIGNMENT",d,null,"QUALIFICATIONS_CHANGED");
        return doctor(h,d);
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public ScheduleRepository.Doctor assign(BrowserAccounts.CurrentAccount session,UUID h,UUID d,UUID dep,String specialty,int minutes,String qualifications) {
        identityWrites.lockPrivilegedIdentityWrites(); var actor=current(session); admin(actor,h); zone(h);
        if (!schedules.activeDepartment(h,dep)||!schedules.eligibleDoctor(h,d)) throw denied("NOT_FOUND");
        try { var result=schedules.assign(h,d,dep,ScheduleInput.name(specialty),ScheduleInput.minutes(minutes),qualifications==null?null:ScheduleInput.name(qualifications)); audit(actor,"HOSPITAL_ADMIN",h,"ASSIGN_DOCTOR","DOCTOR_ASSIGNMENT",d,null,"ASSIGNED"); return result; }
        catch (DataIntegrityViolationException e) { if (state(e,"23505")) throw denied("ASSIGNMENT_EXISTS"); throw e; }
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public ScheduleRepository.Session publish(BrowserAccounts.CurrentAccount session,UUID h,UUID d,OffsetDateTime start,OffsetDateTime end,int minutes) {
        identityWrites.lockPrivilegedIdentityWrites(); var actor=current(session); String role=manager(actor,h,d); var zone=zone(h); doctor(h,d);
        ScheduleInput.validate(start,end,minutes,zone,clock.instant());
        try { var result=schedules.publish(h,d,start,end,minutes); audit(actor,role,h,"PUBLISH_SESSION","SESSION",result.id(),null,"OPEN"); return result; }
        catch (DataIntegrityViolationException e) { if (state(e,"23P01")) throw denied("SESSION_OVERLAP"); if (state(e,"23514")) throw denied("VALIDATION_FAILED"); throw e; }
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public void retire(BrowserAccounts.CurrentAccount session,UUID id) {
        identityWrites.lockPrivilegedIdentityWrites(); var actor=current(session); var scope=schedules.scope(id).orElseThrow(()->denied("NOT_FOUND"));
        String role=manager(actor,scope.hospitalId(),scope.doctorId());
        if (scope.state().equals("CLOSED")) return;
        if (!scope.startsAt().toInstant().isAfter(clock.instant()) && scope.endsAt().toInstant().isAfter(clock.instant())) throw denied("INVALID_STATE");
        try { schedules.retire(id); } catch (org.springframework.dao.DataAccessException e) { if (state(e,"MQ001")) throw denied("UNRESOLVED_VISITS"); throw e; }
        audit(actor,role,scope.hospitalId(),"RETIRE_SESSION","SESSION",id,"OPEN","CLOSED");
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public ScheduleRepository.SlotState block(BrowserAccounts.CurrentAccount session,UUID id,int slot,boolean blocked) {
        identityWrites.lockPrivilegedIdentityWrites(); var actor=current(session); var scope=schedules.scope(id).orElseThrow(()->denied("NOT_FOUND"));
        String role=manager(actor,scope.hospitalId(),scope.doctorId());
        if (!scope.state().equals("OPEN") || !scope.startsAt().toInstant().isAfter(clock.instant())) throw denied("INVALID_STATE");
        boolean previous=schedules.blocked(id,slot).orElseThrow(()->denied("NOT_FOUND"));
        if (previous!=blocked) {
            try { schedules.block(id,slot,blocked); } catch (org.springframework.dao.DataAccessException e) { if (state(e,"MQ002")) throw denied("SLOT_IN_USE"); throw e; }
            // Record the compound slot reference without broadening existing audit shapes.
            audit.recordSlotChange(actor.id(),role,scope.hospitalId(),id,slot,blocked);
        }
        return new ScheduleRepository.SlotState(id,slot,blocked);
    }
}
