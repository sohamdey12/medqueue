package com.medqueue.scheduling.infrastructure;

import com.medqueue.identity.application.DirectoryPage;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class ScheduleRepository {
    public record Department(UUID id, String name) {}
    public record Doctor(UUID doctorId, UUID hospitalId, UUID departmentId, String displayName, String specialty, int defaultMinutes,String qualifications) {}
    public record DirectoryDoctor(UUID doctorId, UUID hospitalId, String displayName, String specialty,
                                  String hospitalName, String departmentName,String qualifications, String startsAt, String endsAt, String zoneId) {}
    public DirectoryPage<DirectoryDoctor> findDoctors(String term, UUID doctor, DirectoryPage.Request request) {
        return page("SELECT d.doctor_id,d.hospital_id,d.display_name,d.specialty,d.qualifications,h.name AS hospital,dep.name AS department,next.starts_at,next.ends_at,h.zone_id",
            """
            FROM public_doctor d JOIN hospital_directory h ON h.id=d.hospital_id
            JOIN department dep ON dep.id=d.department_id AND dep.hospital_id=h.id
            LEFT JOIN LATERAL (
              SELECT s.starts_at,s.ends_at FROM consultation_session s
              WHERE s.doctor_id=d.doctor_id AND s.hospital_id=h.id AND s.queue_state='OPEN' AND s.ends_at>now()
              ORDER BY s.starts_at LIMIT 1
            ) next ON true
            WHERE (CAST(? AS uuid) IS NULL OR d.doctor_id=?) AND (strpos(lower(d.display_name),lower(?))>0 OR strpos(lower(d.specialty),lower(?))>0
               OR strpos(lower(dep.name),lower(?))>0)
            """, "lower(d.display_name),d.doctor_id,h.id",
            (r,n)->new DirectoryDoctor(r.getObject("doctor_id",UUID.class),r.getObject("hospital_id",UUID.class),
                r.getString("display_name"),r.getString("specialty"),r.getString("hospital"),r.getString("department"),r.getString("qualifications"),
                Objects.toString(r.getObject("starts_at",OffsetDateTime.class),null),
                Objects.toString(r.getObject("ends_at",OffsetDateTime.class),null),r.getString("zone_id")),
            request,doctor,doctor,term,term,term);
    }
    public record Session(UUID id, UUID doctorId, String startsAt, String endsAt, int slotMinutes, String queueState, String zoneId) {}
    public record Slot(UUID sessionId, int slotNo, String startsAt, String endsAt, String zoneId) {}
    public record SlotState(UUID sessionId, int slotNo, boolean blocked) {}
    public record Scope(UUID hospitalId, UUID doctorId, OffsetDateTime startsAt, String state, OffsetDateTime endsAt) {}
    private final JdbcTemplate jdbc;
    public ScheduleRepository(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    private static final RowMapper<Department> DEPARTMENT=(r,n)->new Department(r.getObject("id",UUID.class),r.getString("name"));
    private static final RowMapper<Doctor> DOCTOR=(r,n)->new Doctor(r.getObject("doctor_id",UUID.class),r.getObject("hospital_id",UUID.class),r.getObject("department_id",UUID.class),r.getString("display_name"),r.getString("specialty"),r.getInt("default_minutes"),r.getString("qualifications"));
    private static final RowMapper<Session> SESSION=(r,n)->new Session(r.getObject("id",UUID.class),r.getObject("doctor_id",UUID.class),r.getObject("starts_at",OffsetDateTime.class).toString(),r.getObject("ends_at",OffsetDateTime.class).toString(),r.getInt("slot_minutes"),r.getString("queue_state"),r.getString("zone_id"));
    private static final RowMapper<Slot> SLOT=(r,n)->new Slot(r.getObject("session_id",UUID.class),r.getInt("slot_no"),r.getObject("starts_at",OffsetDateTime.class).toString(),r.getObject("ends_at",OffsetDateTime.class).toString(),r.getString("zone_id"));
    private <T> DirectoryPage<T> page(String select, String from, String order, RowMapper<T> mapper, DirectoryPage.Request p, Object... args) {
        long count=Objects.requireNonNull(jdbc.queryForObject("SELECT count(*) "+from,Long.class,args));
        var parameters=new ArrayList<>(Arrays.asList(args)); parameters.add(p.size()); parameters.add(p.offset());
        return new DirectoryPage<>(jdbc.query(select+" "+from+" ORDER BY "+order+" LIMIT ? OFFSET ?",mapper,parameters.toArray()),p.page(),p.size(),count);
    }
    public Optional<String> zone(UUID hospital) { return jdbc.query("SELECT zone_id FROM hospital_directory WHERE id=?",(r,n)->r.getString(1),hospital).stream().findFirst(); }
    public DirectoryPage<Department> departments(UUID hospital,DirectoryPage.Request p) {
        return page("SELECT d.id,d.name","FROM department d JOIN hospital_directory h ON h.id=d.hospital_id WHERE d.hospital_id=? AND d.active","d.name,d.id",DEPARTMENT,p,hospital);
    }
    public DirectoryPage<Doctor> doctors(UUID hospital,UUID department,String specialty,DirectoryPage.Request p) {
        return page("SELECT *","FROM public_doctor WHERE hospital_id=? AND (CAST(? AS uuid) IS NULL OR department_id=?) AND (CAST(? AS text) IS NULL OR lower(specialty)=lower(?))","display_name,doctor_id",DOCTOR,p,hospital,department,department,specialty,specialty);
    }
    public Optional<Doctor> doctor(UUID hospital,UUID doctor) { return jdbc.query("SELECT * FROM public_doctor WHERE hospital_id=? AND doctor_id=?",DOCTOR,hospital,doctor).stream().findFirst(); }
    public DirectoryPage<Slot> slots(UUID h,UUID d,OffsetDateTime from,OffsetDateTime to,DirectoryPage.Request p) {
        String start="s.starts_at+(sl.slot_no-1)*s.slot_minutes*interval '1 minute'";
        return page("SELECT s.id AS session_id,sl.slot_no,"+start+" AS starts_at,"+start+"+s.slot_minutes*interval '1 minute' AS ends_at,h.zone_id",
            "FROM consultation_session s JOIN slot sl ON sl.session_id=s.id JOIN hospital_directory h ON h.id=s.hospital_id JOIN public_doctor d ON d.hospital_id=s.hospital_id AND d.doctor_id=s.doctor_id WHERE s.hospital_id=? AND s.doctor_id=? AND s.queue_state='OPEN' AND NOT sl.blocked AND NOT EXISTS (SELECT FROM appointment a WHERE a.session_id=sl.session_id AND a.slot_no=sl.slot_no AND a.status<>'CANCELLED') AND "+start+">now() AND "+start+"<=now()+interval '30 days' AND "+start+">=? AND "+start+"<?",
            "s.starts_at,sl.slot_no,s.id",SLOT,p,h,d,from,to);
    }
    public DirectoryPage<Session> sessions(UUID h,UUID doctor,OffsetDateTime from,OffsetDateTime to,DirectoryPage.Request p) {
        return page("SELECT s.*,h.zone_id","FROM consultation_session s JOIN hospital_directory h ON h.id=s.hospital_id WHERE s.hospital_id=? AND (CAST(? AS uuid) IS NULL OR s.doctor_id=?) AND s.starts_at>=? AND s.starts_at<?","s.starts_at,s.id",SESSION,p,h,doctor,doctor,from,to);
    }
    public Department createDepartment(UUID hospital,String name) {
        UUID id=UUID.randomUUID(); jdbc.update("INSERT INTO department(id,hospital_id,name) VALUES (?,?,?)",id,hospital,name); return new Department(id,name);
    }
    public boolean activeDepartment(UUID h,UUID d) { return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT FROM department WHERE hospital_id=? AND id=? AND active)",Boolean.class,h,d)); }
    public boolean updateQualifications(UUID hospital, UUID doctor,String qualifications) {
        return jdbc.update("UPDATE doctor_assignment SET qualifications=? WHERE hospital_id=? AND doctor_id=?",qualifications,hospital,doctor)==1;
    }
    public boolean eligibleDoctor(UUID h,UUID d) { return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT FROM hospital_staff_roster WHERE hospital_id=? AND user_id=? AND role='DOCTOR' AND active)",Boolean.class,h,d)); }
    public Doctor assign(UUID h,UUID d,UUID department,String specialty,int minutes,String qualifications) {
        jdbc.update("INSERT INTO doctor_assignment(hospital_id,doctor_id,department_id,specialty,default_minutes,qualifications) VALUES (?,?,?,?,?,?)",h,d,department,specialty,minutes,qualifications);
        return doctor(h,d).orElseThrow();
    }
    public Session publish(UUID h,UUID d,OffsetDateTime from,OffsetDateTime to,int minutes) {
        UUID id=UUID.randomUUID(); jdbc.update("INSERT INTO consultation_session(id,hospital_id,doctor_id,starts_at,ends_at,slot_minutes) VALUES (?,?,?,?,?,?)",id,h,d,from,to,minutes);
        return jdbc.queryForObject("SELECT s.*,h.zone_id FROM consultation_session s JOIN hospital_directory h ON h.id=s.hospital_id WHERE s.id=?",SESSION,id);
    }
    public Optional<Scope> scope(UUID id) { return jdbc.query("SELECT hospital_id,doctor_id,starts_at,queue_state,ends_at FROM consultation_session WHERE id=?",(r,n)->new Scope(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getObject(3,OffsetDateTime.class),r.getString(4),r.getObject(5,OffsetDateTime.class)),id).stream().findFirst(); }
    public void retire(UUID id) { jdbc.update("UPDATE consultation_session SET queue_state='CLOSED' WHERE id=?",id); }
    public Optional<Boolean> blocked(UUID id,int slot) { return jdbc.query("SELECT blocked FROM slot WHERE session_id=? AND slot_no=?",(r,n)->r.getBoolean(1),id,slot).stream().findFirst(); }
    public void block(UUID id,int slot,boolean blocked) { jdbc.update("UPDATE slot SET blocked=? WHERE session_id=? AND slot_no=?",blocked,id,slot); }
}
