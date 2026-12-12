package com.badmintonbooking.config;

import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Dữ liệu mẫu cho database SOA mới sau khi Flyway đã nhập danh mục cụm sân. */
@Component
@Profile("soa-booking & demo & !prod")
public class SoaDemoData implements CommandLineRunner {
    private final JdbcTemplate db;
    private final PasswordEncoder passwords;

    public SoaDemoData(JdbcTemplate db, PasswordEncoder passwords) {
        this.db = db;
        this.passwords = passwords;
    }

    @Override
    @Transactional
    public void run(String... args) {
        if (!db.queryForObject("select current_database()", String.class).endsWith("_soa")) {
            throw new IllegalStateException("Dữ liệu mẫu cần database riêng có đuôi _soa");
        }
        if (db.queryForObject("select exists(select from users) or exists(select from courts)", Boolean.class)) return;
        var accounts = java.util.Map.of("customer", "CUSTOMER", "customer2", "CUSTOMER",
                "owner", "COURT_OWNER", "admin", "SYSTEM_ADMIN");
        for (var account : accounts.entrySet()) {
            String name = account.getKey();
            String role = account.getValue();
            db.update("""
                    insert into users(email,password_hash,full_name,role,status,provider)
                    values(?,?,?,?,'ACTIVE','LOCAL')
                    """, name + "@smashcourt.vn", passwords.encode("123456"), "Demo " + name, role);
        }
        db.update("update facilities set owner_id=(select id from users where role='COURT_OWNER') where owner_id is null");
        db.update("""
                insert into courts(facility_id,name,court_number,court_type,base_price_per_hour,status)
                select id,'Sân '||i,i,case when i=1 then 'VIP' else 'STANDARD' end,
                       coalesce(nullif(min_price,0),80000),'ACTIVE'
                from facilities cross join generate_series(1,3) i order by id,i
                """);
        db.update("""
                insert into price_rules(facility_id,court_id,name,day_of_week,day_type,customer_type,
                                        start_time,end_time,price_per_slot,slot_duration_minutes)
                select f.id,c.id,case when peak then 'Cao điểm' else 'Thấp điểm' end,0,'ALL','CASUAL',
                       case when peak then time '17:00' else time '00:00' end,
                       case when peak then time '23:59' else time '17:00' end,
                       case when peak then coalesce(nullif(max_price,0),140000) else c.base_price_per_hour end,60
                from facilities f join courts c on c.facility_id=f.id cross join (values(true),(false)) t(peak)
                """);
    }
}
