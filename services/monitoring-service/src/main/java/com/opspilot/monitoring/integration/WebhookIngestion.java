package com.opspilot.monitoring.integration;

import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import com.opspilot.monitoring.exception.MonitoringProblems.Rejected;
import com.opspilot.monitoring.integration.WebhookContracts.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WebhookIngestion {
    private final JdbcTemplate db;
    private final IntegrationManagement integrations;
    private final int conditions,pending;

    public WebhookIngestion(JdbcTemplate db,IntegrationManagement integrations,
            @Value("${monitoring.webhooks.max-conditions:1000}") int conditions,
            @Value("${monitoring.webhooks.max-pending:1000}") int pending) {
        if (conditions<1 || conditions>100000 || pending<1 || pending>100000)
            throw new IllegalArgumentException("Invalid webhook capacity limits");
        this.db=db;
        this.integrations=integrations;
        this.conditions=conditions;
        this.pending=pending;
    }

    @Transactional
    public Receipt accept(UUID id,byte[] credential,Event event) {
        var owner=integrations.lockAuthenticated(id,credential);
        String key=event.conditionKey().strip(), eventId=event.eventId().strip(), title=event.title().strip();
        String description=event.description()==null?null:event.description().strip();
        var occurrence=event.occurredAt().truncatedTo(ChronoUnit.MICROS);
        if (occurrence.isBefore(Instant.EPOCH) || occurrence.isAfter(Instant.now().plusSeconds(300))
                || invalidText(key) || invalidText(eventId) || invalidText(title) || invalidText(description))
            throw new Rejected(HttpStatus.BAD_REQUEST,"Invalid webhook event fields.");
        byte[] hash=WebhookDigests.fields("payload-v1",eventId,key,Long.toString(event.sequence()),event.status().name(),
                event.severity().name(),title,description,occurrence.toString());
        var prior=db.query("select id,payload_hash from webhook_deliveries where integration_id=? and event_id=?",
                (r,n)-> {
                    if (!MessageDigest.isEqual(hash,r.getBytes(2))) throw conflict();
                    return new Receipt(r.getObject(1,UUID.class),"DUPLICATE");
                },id,eventId);
        if (!prior.isEmpty()) return prior.getFirst();
        var highest=db.queryForList("select highest_sequence from webhook_conditions where integration_id=? and condition_key=?",
                Long.class,id,key);
        if (!highest.isEmpty() && event.sequence()<=highest.getFirst() && Boolean.TRUE.equals(db.queryForObject("""
                select exists(select 1 from webhook_deliveries where integration_id=? and condition_key=? and producer_sequence=?)
                """,Boolean.class,id,key,event.sequence()))) throw conflict();
        boolean stale=!highest.isEmpty() && event.sequence()<highest.getFirst();
        if (highest.isEmpty() && db.queryForObject("select count(*) from webhook_conditions where integration_id=?",Long.class,id)>=conditions)
            throw IntegrationManagement.limited(60,"Tracked condition limit reached.");
        if (!stale && db.queryForObject("""
                select count(*) from health_transition_events where integration_id=? and processed_at is null
                """,Long.class,id)>=pending) throw IntegrationManagement.limited(5,"Pending delivery limit reached.");
        if (!stale) db.update("""
                insert into webhook_conditions(integration_id,condition_key,highest_sequence) values (?,?,?)
                on conflict (integration_id,condition_key) do update set highest_sequence=excluded.highest_sequence
                """,id,key,event.sequence());
        UUID delivery=UUID.randomUUID();
        db.update("""
                insert into webhook_deliveries(id,integration_id,condition_key,event_id,producer_sequence,payload_hash,
                    status,severity,title,description,occurred_at,stale) values (?,?,?,?,?,?,?,?,?,?,?,?)
                """,delivery,id,key,eventId,event.sequence(),hash,event.status().name(),event.severity().name(),title,description,
                occurrence.atOffset(ZoneOffset.UTC),stale);
        if (!stale) db.update("""
                insert into health_transition_events(id,organization_id,service_id,integration_id,delivery_id,event_type,observed_at)
                select ?,?,?,integration_id,id,?,received_at from webhook_deliveries where id=?
                """,UUID.randomUUID(),owner.tenant(),owner.service(), "EXTERNAL_"+event.status().name(),delivery);
        return new Receipt(delivery,stale?"STALE":"ACCEPTED");
    }

    static boolean invalidText(String value) {
        return value!=null && (value.indexOf(0)>=0 || !java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(value));
    }

    private static Rejected conflict() { return new Rejected(HttpStatus.CONFLICT,"Event identity or condition sequence already used."); }
}
