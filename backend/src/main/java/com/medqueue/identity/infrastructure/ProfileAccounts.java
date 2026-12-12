package com.medqueue.identity.infrastructure;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ProfileAccounts {
    private final JdbcTemplate jdbc;
    public ProfileAccounts(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public record Details(String phone,String address,String gender,java.time.LocalDate birthDate,boolean phoneVerified) {}
    public record Recovery(UUID patient,long version) {}
    public java.util.Optional<Details> details(UUID patient) {
        return jdbc.query("SELECT * FROM patient_contact WHERE patient_id=?",(r,n)->new Details(r.getString("phone"),
            r.getString("address"),r.getString("gender"),r.getObject("birth_date",java.time.LocalDate.class),r.getBoolean("phone_verified")),patient).stream().findFirst();
    }
    public void saveDetails(UUID patient,Details d) {
        jdbc.update("INSERT INTO patient_contact(patient_id,phone,address,gender,birth_date,phone_verified) VALUES (?,?,?,?,?,?)",
            patient,d.phone(),d.address(),d.gender(),d.birthDate(),d.phoneVerified());
    }
    public Recovery recovery(String phone) {
        return jdbc.query("SELECT a.id,a.authorization_version FROM account a JOIN patient_contact c ON a.id=c.patient_id WHERE c.phone=? AND c.phone_verified AND a.active AND a.kind='PATIENT'",
            (r,n)->new Recovery(r.getObject("id",UUID.class),r.getLong("authorization_version")),phone).stream().findFirst().orElse(null);
    }
    public boolean resetPassword(Recovery r,String phone,String hash) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT medqueue.reset_patient_password(?,?,?,?)",Boolean.class,r.patient(),phone,r.version(),hash));
    }
    public boolean verifyPhone(UUID patient,String phone) {
        return jdbc.update("UPDATE patient_contact SET phone_verified=true WHERE patient_id=? AND phone=?",patient,phone)==1;
    }
    public boolean insertPatient(UUID id, String email, String displayName, String hash) {
        return jdbc.update("""
                INSERT INTO account(id,email,display_name,password_hash,kind)
                VALUES (?,?,?,?,'PATIENT') ON CONFLICT (email) DO NOTHING
                """, id, email, displayName, hash) == 1;
    }

    /** Serialize own-profile updates with account deactivation and other account-row writers. */
    public boolean lockActive(UUID id) {
        return !jdbc.query("SELECT id FROM account WHERE id=? AND active AND password_hash IS NOT NULL FOR UPDATE",
                (rs, row) -> rs.getObject("id", UUID.class), id).isEmpty();
    }

    public void changeDisplayName(UUID id, String name) {
        if (jdbc.update("UPDATE account SET display_name=? WHERE id=? AND active AND password_hash IS NOT NULL",
                name, id) != 1) throw new IllegalStateException("Locked account unavailable.");
    }
}
