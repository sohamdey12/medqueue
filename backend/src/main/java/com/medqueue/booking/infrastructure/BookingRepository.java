package com.medqueue.booking.infrastructure;

import com.medqueue.identity.application.DirectoryPage;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class BookingRepository {
    public record Appointment(UUID id,UUID sessionId,int slotNo,UUID hospitalId,UUID doctorId,String startsAt,String zoneId,String status,UUID previousId,String createdAt) {}
    public record Candidate(UUID hospitalId,OffsetDateTime startsAt,boolean blocked,boolean eligible,boolean taken) {}
    public record Receipt(String hash,String body) {}
    private static final String START="s.starts_at+(sl.slot_no-1)*s.slot_minutes*interval '1 minute'";
    private static final String JOIN="FROM appointment a JOIN slot sl ON sl.session_id=a.session_id AND sl.slot_no=a.slot_no JOIN consultation_session s ON s.id=sl.session_id JOIN booking_hospital_zone h ON h.id=s.hospital_id";
    private static final String SELECT="SELECT a.id,a.session_id,a.slot_no,s.hospital_id,s.doctor_id,"+START+" AS starts_at,h.zone_id,a.status,a.previous_id,a.created_at ";
    private static final RowMapper<Appointment> APPOINTMENT=(r,n)->new Appointment(r.getObject("id",UUID.class),r.getObject("session_id",UUID.class),r.getInt("slot_no"),r.getObject("hospital_id",UUID.class),r.getObject("doctor_id",UUID.class),r.getObject("starts_at",OffsetDateTime.class).toString(),r.getString("zone_id"),r.getString("status"),r.getObject("previous_id",UUID.class),r.getObject("created_at",OffsetDateTime.class).toString());
    private final JdbcTemplate jdbc;
    public BookingRepository(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    public Optional<Candidate> candidate(UUID session,int slot) {
        return jdbc.query("SELECT s.hospital_id,"+START+" AS starts_at,sl.blocked,(d.doctor_id IS NOT NULL AND s.queue_state='OPEN') AS eligible,EXISTS(SELECT FROM appointment a WHERE a.session_id=s.id AND a.slot_no=sl.slot_no AND a.status<>'CANCELLED') AS taken FROM slot sl JOIN consultation_session s ON s.id=sl.session_id LEFT JOIN public_doctor d ON d.hospital_id=s.hospital_id AND d.doctor_id=s.doctor_id WHERE s.id=? AND sl.slot_no=?",(r,n)->new Candidate(r.getObject(1,UUID.class),r.getObject(2,OffsetDateTime.class),r.getBoolean(3),r.getBoolean(4),r.getBoolean(5)),session,slot).stream().findFirst();
    }
    public Optional<Receipt> receipt(UUID actor,UUID key) { return jdbc.query("SELECT request_hash,response_body::text FROM command_receipt WHERE actor_id=? AND key=?",(r,n)->new Receipt(r.getString(1),r.getString(2)),actor,key).stream().findFirst(); }
    public void receipt(UUID actor,UUID key,String hash,String response) { jdbc.update("INSERT INTO command_receipt(actor_id,key,request_hash,response_status,response_body) VALUES (?,?,?,201,CAST(? AS jsonb))",actor,key,hash,response); }
    public Appointment create(UUID actor,UUID session,int slot) {
        return create(actor,session,slot,null);
    }
    public Appointment create(UUID actor,UUID session,int slot,UUID previous) {
        UUID id=UUID.randomUUID(); jdbc.update("INSERT INTO appointment(id,session_id,slot_no,patient_id,previous_id) VALUES (?,?,?,?,?)",id,session,slot,actor,previous); return own(actor,id).orElseThrow();
    }
    public Optional<Appointment> own(UUID actor,UUID id) { return jdbc.query(SELECT+JOIN+" WHERE a.patient_id=? AND a.id=?",APPOINTMENT,actor,id).stream().findFirst(); }
    public DirectoryPage<Appointment> own(UUID actor,boolean upcoming,DirectoryPage.Request p) {
        String filter=" WHERE a.patient_id=? AND "+(upcoming?"a.status='CONFIRMED' AND "+START+">now()":"(a.status<>'CONFIRMED' OR "+START+"<=now())");
        long count=Objects.requireNonNull(jdbc.queryForObject("SELECT count(*) "+JOIN+filter,Long.class,actor));
        return new DirectoryPage<>(jdbc.query(SELECT+JOIN+filter+" ORDER BY starts_at "+(upcoming?"ASC":"DESC")+",a.id LIMIT ? OFFSET ?",APPOINTMENT,actor,p.size(),p.offset()),p.page(),p.size(),count);
    }
    public Appointment cancel(UUID actor,UUID id) { jdbc.update("UPDATE appointment SET status='CANCELLED',updated_at=now() WHERE patient_id=? AND id=? AND status='CONFIRMED'",actor,id); return own(actor,id).orElseThrow(); }
    public boolean checkedIn(UUID id) { return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT FROM queue_entry WHERE appointment_id=?)",Boolean.class,id)); }
    public void inbox(UUID actor,UUID appointment,String kind) { jdbc.update("INSERT INTO inbox_item(id,recipient_id,appointment_id,kind) VALUES (?,?,?,?)",UUID.randomUUID(),actor,appointment,kind); }
}
