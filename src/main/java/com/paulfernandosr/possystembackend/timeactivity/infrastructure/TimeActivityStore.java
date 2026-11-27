package com.paulfernandosr.possystembackend.timeactivity.infrastructure;

import com.paulfernandosr.possystembackend.timeactivity.domain.TimeActivity.*;
import com.paulfernandosr.possystembackend.timeactivity.domain.port.TimeActivityRepository;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public class TimeActivityStore implements TimeActivityRepository {
    private final JdbcClient jdbc;

    public TimeActivityStore(JdbcClient jdbc) { this.jdbc = jdbc; }

    public Optional<Actor> actor(String username) {
        return jdbc.sql("""
                SELECT u.id, u.username, r.name::text role, e.enabled_since
                FROM users u JOIN roles r ON r.id = u.role_id
                LEFT JOIN time_activity_enrollment e ON e.user_id = u.id AND e.enabled AND e.enabled_since<=clock_timestamp()
                WHERE u.username = :username AND u.enabled
                """).param("username", username).query((rs, n) -> {
                    Timestamp enrolled = rs.getTimestamp("enabled_since");
                    return new Actor(rs.getLong("id"), rs.getString("username"), rs.getString("role"),
                            enrolled == null ? null : enrolled.toInstant());
                }).optional();
    }

    public List<Long> team(long viewer) {
        return jdbc.sql("""
                SELECT u.id FROM users u
                JOIN roles r ON r.id = u.role_id
                WHERE r.name::text IN ('ADMINISTRATOR','CASHIER','WHOLESALER','WAREHOUSE','CLIENTE')
                ORDER BY u.id LIMIT 5001
                """).query(Long.class).list();
    }

    public void enrollAutomatically(long userId, Instant since) {
        // The caller owns a verified session. Serialize only this module's state, never business rows.
        jdbc.sql("SELECT pg_advisory_xact_lock(74192,hashtext(:id))").param("id",String.valueOf(userId)).query((r,n)->0).single();
        jdbc.sql("""
                INSERT INTO time_activity_enrollment(user_id,enabled,enabled_since) VALUES(:id,true,LEAST(:since,clock_timestamp()))
                ON CONFLICT(user_id) DO UPDATE SET enabled=true,enabled_since=EXCLUDED.enabled_since,disabled_at=NULL
                WHERE NOT time_activity_enrollment.enabled OR time_activity_enrollment.enabled_since>clock_timestamp()
                """).param("id",userId).param("since",Timestamp.from(since)).update();
        if (jdbc.sql("SELECT to_regclass('time_activity_enrollment_period') IS NOT NULL").query(Boolean.class).single()) {
            jdbc.sql("""
                    UPDATE time_activity_enrollment_period SET ended_at=GREATEST(started_at,:since)
                    WHERE user_id=:id AND ended_at IS NULL AND started_at<>(SELECT enabled_since FROM time_activity_enrollment WHERE user_id=:id)
                    """).param("id",userId).param("since",Timestamp.from(since)).update();
            jdbc.sql("""
                    INSERT INTO time_activity_enrollment_period(user_id,started_at)
                    SELECT user_id,enabled_since FROM time_activity_enrollment WHERE user_id=:id
                    ON CONFLICT(user_id) WHERE ended_at IS NULL DO NOTHING
                    """).param("id",userId).update();
        }
    }

    public List<Person> people(List<Long> users) {
        if(users.isEmpty()) return List.of();
        return jdbc.sql("""
                SELECT u.id,u.username,r.name::text role,u.enabled FROM users u JOIN roles r ON r.id=u.role_id
                WHERE u.id IN (:users) AND r.name::text IN ('ADMINISTRATOR','CASHIER','WHOLESALER','WAREHOUSE','CLIENTE')
                ORDER BY lower(u.username),u.id LIMIT 5001
                """).param("users",users).query((r,n)->new Person(r.getLong(1),r.getString(2),r.getString(3),r.getBoolean(4))).list();
    }

    public List<OperationCount> operationCounts(List<Long> users,long from,long until,String module,String role) {
        if(users.isEmpty() || !jdbc.sql("SELECT to_regclass('time_activity_operation_event') IS NOT NULL").query(Boolean.class).single()) return List.of();
        return jdbc.sql("""
                SELECT user_id,
                  count(DISTINCT (kind,reference)) FILTER(WHERE phase='CONFIRMED' AND reference IS NOT NULL) confirmed,
                  count(DISTINCT operation_id) FILTER(WHERE phase='SERVER_ACCEPTED') accepted,
                  count(DISTINCT attempt_id) FILTER(WHERE phase='SERVER_REJECTED') rejected
                FROM time_activity_operation_event WHERE user_id IN (:users) AND time_ms>=:from AND time_ms<:until
                  AND source='SERVER' AND (:module IS NULL OR module=:module) AND (:role IS NULL OR role=:role)
                GROUP BY user_id
                """).param("users",users).param("from",from).param("until",until)
                .param("module",module,Types.VARCHAR).param("role",role,Types.VARCHAR)
                .query((r,n)->new OperationCount(r.getLong(1),r.getLong(2),r.getLong(3),r.getLong(4))).list();
    }

    public boolean save(Actor actor, Observation o, int idleMinutes, int policy) {
        int inserted = jdbc.sql("""
                INSERT INTO time_activity_observation
                    (event_id, user_id, username, role, module, start_ms, end_ms, interaction_ms, idle_minutes, policy_version)
                VALUES (:id,:userId,:username,:role,:module,:start,:end,:interaction,:idle,:policy)
                ON CONFLICT (event_id) DO NOTHING
                """).param("id", o.eventId()).param("userId", actor.userId()).param("username", actor.username())
                .param("role", actor.role()).param("module", o.module()).param("start", o.start()).param("end", o.end())
                .param("interaction", o.lastInteraction(), Types.BIGINT).param("idle", idleMinutes).param("policy", policy).update();
        if (inserted == 1) return true;
        boolean same = jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM time_activity_observation WHERE event_id = :id
                AND user_id = :userId AND module = :module AND start_ms = :start AND end_ms = :end
                AND interaction_ms IS NOT DISTINCT FROM CAST(:interaction AS bigint) AND policy_version = :policy)
                """).param("id", o.eventId()).param("userId", actor.userId()).param("module", o.module())
                .param("start", o.start()).param("end", o.end()).param("interaction", o.lastInteraction(), Types.BIGINT)
                .param("policy", policy).query(Boolean.class).single();
        if (!same) throw new IllegalArgumentException("Conflicting observation ID");
        return false;
    }

    public List<Segment> observations(List<Long> users, long from, long until) {
        return jdbc.sql("""
                SELECT event_id, user_id, username, role, module, start_ms, end_ms, interaction_ms, idle_minutes
                FROM time_activity_observation
                WHERE user_id IN (:users) AND start_ms >= :lower AND start_ms < :until AND end_ms > :from
                ORDER BY user_id, start_ms, event_id LIMIT :limit
                """).param("users", users).param("lower", from - 45_000).param("from", from).param("until", until)
                .param("limit", MAX_SEGMENTS + 1).query((rs, n) -> new Segment(
                        rs.getObject("event_id", java.util.UUID.class), rs.getLong("user_id"), rs.getString("username"),
                        rs.getString("role"), rs.getString("module"), rs.getLong("start_ms"), rs.getLong("end_ms"),
                        rs.getObject("interaction_ms", Long.class), rs.getLong("idle_minutes") * 60_000)).list();
    }

    public boolean hasSaleJournal() {
        return commercialTimestamp("sale_create_idempotency","completed_at",Set.of("user_id","sale_id","response_json","completed_at"),"j").isPresent();
    }
    public boolean hasProformas() {
        return commercialTimestamp("proforma","created_at",Set.of("created_by","series","number","created_at"),"p").isPresent();
    }

    /** Schema names and SQL expressions are fixed internally, never selected by a request. */
    private Optional<String> commercialTimestamp(String table,String column,Set<String> required,String alias) {
        Map<String,Integer> columns=jdbc.sql("SELECT attname,atttypid::integer FROM pg_attribute WHERE attrelid=to_regclass(:table) AND attnum>0 AND NOT attisdropped")
                .param("table",table).query((rs,n)->Map.entry(rs.getString("attname"),rs.getInt("atttypid")))
                .list().stream().collect(Collectors.toMap(Map.Entry::getKey,Map.Entry::getValue));
        if(!columns.keySet().containsAll(required)) return Optional.empty();
        // Existing local timestamps describe Lima; timestamptz already represents an instant.
        return switch(columns.get(column)) {
            case 1114 -> Optional.of("("+alias+"."+column+" AT TIME ZONE 'America/Lima')");
            case 1184 -> Optional.of(alias+"."+column);
            default -> Optional.empty();
        };
    }

    private static final String SALE_QUERY = """
            SELECT DISTINCT ON (j.sale_id) 'SALE' kind, j.completed_at happened_at, u.username actor,
              concat_ws('-', j.response_json->>'series', j.response_json->>'number') reference
            FROM sale_create_idempotency j JOIN users u ON u.id = j.user_id
            WHERE j.user_id IN (:users) AND j.completed_at >= :from AND j.completed_at < :until
              AND j.sale_id IS NOT NULL AND j.response_json IS NOT NULL
              AND /*ENROLLMENT*/
            ORDER BY j.sale_id, j.completed_at
            """;
    private static final String PROFORMA_QUERY = """
            SELECT 'PROFORMA' kind, p.created_at happened_at, u.username actor,
              concat_ws('-', p.series, p.number) reference
            FROM proforma p JOIN users u ON u.id = p.created_by
            WHERE p.created_by IN (:users) AND p.created_at >= :from AND p.created_at < :until
              AND /*ENROLLMENT*/
            """;

    public List<BusinessResult> results(List<Long> users, long from, long until, boolean sales, boolean proformas) {
        if (!sales && !proformas) return List.of();
        String source = sources(sales, proformas);
        return jdbc.sql("SELECT * FROM (" + source + ") results ORDER BY happened_at DESC, kind, reference LIMIT 101")
                .param("users", users).param("from", Timestamp.from(Instant.ofEpochMilli(from)))
                .param("until", Timestamp.from(Instant.ofEpochMilli(until)))
                .query((rs, n) -> new BusinessResult(rs.getString("kind"), rs.getString("reference"),
                        rs.getString("actor"), rs.getTimestamp("happened_at").toInstant().toEpochMilli())).list();
    }

    public Long resultCount(List<Long> users, long from, long until, boolean sales, boolean proformas) {
        if (!sales && !proformas) return null;
        return jdbc.sql("SELECT count(*) FROM (" + sources(sales, proformas) + ") results")
                .param("users", users).param("from", Timestamp.from(Instant.ofEpochMilli(from)))
                .param("until", Timestamp.from(Instant.ofEpochMilli(until))).query(Long.class).single();
    }

    private String sources(boolean sales, boolean proformas) {
        String sale=sales?SALE_QUERY.replace("/*ENROLLMENT*/",enrollment("j.user_id","j.completed_at")).replace("j.completed_at",commercialTimestamp("sale_create_idempotency","completed_at",Set.of("user_id","sale_id","response_json","completed_at"),"j").orElseThrow(()->new IllegalStateException("Commercial sale schema unavailable"))):null;
        String proforma=proformas?PROFORMA_QUERY.replace("/*ENROLLMENT*/",enrollment("p.created_by","p.created_at")).replace("p.created_at",commercialTimestamp("proforma","created_at",Set.of("created_by","series","number","created_at"),"p").orElseThrow(()->new IllegalStateException("Commercial proforma schema unavailable"))):null;
        if (sales && proformas) return "(" + sale + ") UNION ALL (" + proforma + ")";
        return sales ? sale : proforma;
    }
    private String enrollment(String user,String time) {
        boolean periods=jdbc.sql("SELECT to_regclass('time_activity_enrollment_period') IS NOT NULL").query(Boolean.class).single();
        return periods?"EXISTS(SELECT 1 FROM time_activity_enrollment_period ep WHERE ep.user_id="+user+" AND "+time+">=ep.started_at AND (ep.ended_at IS NULL OR "+time+"<ep.ended_at))"
            :"EXISTS(SELECT 1 FROM time_activity_enrollment e WHERE e.user_id="+user+" AND "+time+">=e.enabled_since AND (e.enabled OR "+time+"<e.disabled_at))";
    }
}
