package com.opspilot.monitoring.integration;

import java.security.MessageDigest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.UUID;

import com.opspilot.monitoring.exception.MonitoringProblems.Rejected;
import com.opspilot.monitoring.service.api.ServiceContracts.PageView;
import com.opspilot.monitoring.integration.WebhookContracts.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.ErrorResponseException;

@Service
public class IntegrationManagement {
    private static final String SAFE = """
            select id,service_id,name,type,enabled,created_at,updated_at,rotated_at from alert_integrations
            """;
    private final JdbcTemplate db;
    private final int rate;
    public IntegrationManagement(JdbcTemplate db,@Value("${monitoring.webhooks.rate-per-minute:100}") int rate) {
        if (rate<1 || rate>10000) throw new IllegalArgumentException("Invalid webhook rate limit");
        this.db=db;
        this.rate=rate;
    }

    static Rejected unauthorized() { return new Rejected(HttpStatus.UNAUTHORIZED,"Invalid integration credential."); }
    private static Rejected missing() { return new Rejected(HttpStatus.NOT_FOUND,"Integration or service not found."); }
    private static Rejected inactive() { return new Rejected(HttpStatus.CONFLICT,"The service or integration is inactive."); }

    static ErrorResponseException limited(int seconds,String detail) {
        var error=new ErrorResponseException(HttpStatus.TOO_MANY_REQUESTS,
                ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS,detail),null);
        error.getHeaders().set("Retry-After",Integer.toString(seconds));
        return error;
    }

    private boolean lockService(UUID tenant,UUID service) {
        return db.queryForList("select is_active from services where organization_id=? and id=? for update",
                Boolean.class,tenant,service).stream().findFirst().orElseThrow(IntegrationManagement::missing);
    }

    @Transactional
    public Issued create(UUID tenant,Create request) {
        if (WebhookIngestion.invalidText(request.name())) throw new Rejected(HttpStatus.BAD_REQUEST,"Invalid integration name.");
        if (!lockService(tenant,request.serviceId())) throw inactive();
        UUID id=UUID.randomUUID();
        String token=WebhookDigests.token();
        db.update("insert into alert_integrations(id,organization_id,service_id,name,type,credential_hash) values (?,?,?,?,?,?)",
                id,tenant,request.serviceId(),request.name().strip(),request.type().name(),WebhookDigests.credential(token));
        return new Issued(detail(tenant,id),token);
    }

    public Integration detail(UUID tenant,UUID id) {
        return db.query(SAFE+" where organization_id=? and id=?",IntegrationManagement::view,tenant,id)
                .stream().findFirst().orElseThrow(IntegrationManagement::missing);
    }
    private static Integration view(ResultSet r,int ignored) throws SQLException {
        var rotated=r.getObject("rotated_at",OffsetDateTime.class);
        return new Integration(r.getObject("id",UUID.class),r.getObject("service_id",UUID.class),r.getString("name"),
                Type.valueOf(r.getString("type")),r.getBoolean("enabled"),r.getTimestamp("created_at").toInstant(),
                r.getTimestamp("updated_at").toInstant(),rotated==null?null:rotated.toInstant());
    }
    public PageView<Integration> list(UUID tenant,int page,int size) {
        if (page<0 || page>1000 || size<1 || size>100) throw new Rejected(HttpStatus.BAD_REQUEST,"Invalid page or size.");
        var rows=db.query(SAFE+" where organization_id=? order by created_at desc,id desc limit ? offset ?",
                IntegrationManagement::view,tenant,size+1,page*size);
        return new PageView<>(rows.subList(0,Math.min(size,rows.size())),page,size,rows.size()>size);
    }

    @Transactional
    public Issued rotate(UUID tenant,UUID id) {
        UUID service=detail(tenant,id).serviceId();
        if (!lockService(tenant,service) || !detail(tenant,id).enabled()) throw inactive();
        String token=WebhookDigests.token();
        db.update("""
                update alert_integrations set credential_hash=?,rotated_at=statement_timestamp(),updated_at=statement_timestamp(),
                version=version+1 where organization_id=? and id=?
                """,WebhookDigests.credential(token),tenant,id);
        return new Issued(detail(tenant,id),token);
    }
    @Transactional
    public void disable(UUID tenant,UUID id) {
        UUID service=detail(tenant,id).serviceId();
        lockService(tenant,service);
        if (db.update("""
                update alert_integrations set enabled=false,updated_at=clock_timestamp(),version=version+1
                where organization_id=? and id=? and enabled
                """,tenant,id)==1) {
            db.update("""
                    insert into health_transition_events(id,organization_id,service_id,integration_id,event_type,observed_at)
                    values (?,?,?,?,'INTEGRATION_DISABLED',clock_timestamp())
                    """,UUID.randomUUID(),tenant,service,id);
        }
    }

    record Owner(UUID tenant,UUID service) {}
    private Owner authenticate(UUID id,byte[] supplied) {
        var matches=db.query("""
                select i.organization_id,i.service_id,i.credential_hash from alert_integrations i join services s on s.id=i.service_id
                where i.id=? and i.enabled and s.is_active
                """,(r,n)->MessageDigest.isEqual(r.getBytes(3),supplied)
                ? new Owner(r.getObject(1,UUID.class),r.getObject(2,UUID.class)) : null,id);
        if (matches.isEmpty() || matches.getFirst()==null) throw unauthorized();
        return matches.getFirst();
    }

    Owner lockAuthenticated(UUID id,byte[] supplied) {
        Owner owner=authenticate(id,supplied);
        lockService(owner.tenant,owner.service);
        return authenticate(id,supplied);
    }

    @Transactional
    public void admit(UUID id,byte[] digest) {
        lockAuthenticated(id,digest);
        int changed=db.update("""
                update alert_integrations set rate_count=case when rate_window=date_trunc('minute',statement_timestamp())
                  then rate_count+1 else 1 end,rate_window=date_trunc('minute',statement_timestamp())
                where id=? and (rate_window is distinct from date_trunc('minute',statement_timestamp()) or rate_count<?)
                """,id,rate);
        if(changed==0) throw limited(60,"Integration request limit reached.");
    }
}
