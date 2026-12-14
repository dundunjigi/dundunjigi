package com.dundunjigi.be.repository;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Post-meal check-ins and their optional per-meal hunger record. */
@Repository
public class FeedbackSatietyRepository {

    private final JdbcTemplate jdbc;

    public FeedbackSatietyRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public UUID upsertCheckin(UUID mealId, int offsetHours, int satietyPct) {
        return jdbc.queryForObject("""
                insert into satiety_checkins (id, meal_id, checkin_offset_hours, satiety_pct)
                values (?, ?, ?, ?)
                on conflict (meal_id, checkin_offset_hours) do update set satiety_pct = excluded.satiety_pct
                returning id
                """, UUID.class, UUID.randomUUID(), mealId, offsetHours, satietyPct);
    }

    public Integer storeHungerReturn(UUID mealId, Integer minutes, String comment) {
        if (minutes == null && comment == null) {
            return jdbc.query("select hunger_return_minutes from satiety_logs where meal_id = ?",
                    rs -> rs.next() ? rs.getObject(1, Integer.class) : null, mealId);
        }
        return jdbc.queryForObject("""
                insert into satiety_logs (id, meal_id, logged_at, hunger_return_minutes, user_comment)
                values (?, ?, clock_timestamp(), ?, ?)
                on conflict (meal_id) do update set
                    hunger_return_minutes = coalesce(excluded.hunger_return_minutes, satiety_logs.hunger_return_minutes),
                    user_comment = coalesce(excluded.user_comment, satiety_logs.user_comment)
                returning hunger_return_minutes
                """, Integer.class, UUID.randomUUID(), mealId, minutes, comment);
    }
}
