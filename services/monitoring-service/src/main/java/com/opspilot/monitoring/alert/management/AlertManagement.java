package com.opspilot.monitoring.alert.management;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;

import com.opspilot.monitoring.alert.api.AlertContracts.*;
import com.opspilot.monitoring.alert.enums.*;
import com.opspilot.monitoring.exception.MonitoringProblems.Rejected;
import com.opspilot.monitoring.healthtransition.enums.HealthTransitionEventType;
import com.opspilot.monitoring.security.MonitoringPrincipal;
import com.opspilot.monitoring.service.api.ServiceContracts.PageView;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class AlertManagement {
    private static final String FIELDS = """
            select a.id,a.service_id,s.name service_name,a.source,a.alert_type,a.title,a.description,a.severity,
                   a.status,a.occurrence_count,a.first_seen_at,a.last_seen_at,a.created_at,a.updated_at,
                   a.resolved_at,a.resolution_reason,a.acknowledged_at,a.acknowledged_by
            """;
    private static final String SERVICE = """
             from alerts a join services s on s.organization_id=a.organization_id and s.id=a.service_id
            """;
    private final JdbcClient db;

    public AlertManagement(JdbcClient db) { this.db = db; }

    public PageView<AlertView> list(UUID tenant, Filters filters, int page, int size, String sort) {
        validatePage(page,size);
        String direction = direction(sort,"firstSeenAt");
        validateDate(filters.from());
        validateDate(filters.to());
        if (filters.from()!=null && filters.to()!=null && !filters.from().isBefore(filters.to()))
            throw invalid("The start must precede the end.");
        var sql = new StringBuilder(FIELDS + SERVICE + " where a.organization_id=:tenant");
        var args = new HashMap<String,Object>();
        args.put("tenant",tenant);
        if (filters.status()!=null) { sql.append(" and a.status=:status"); args.put("status",filters.status().name()); }
        if (filters.severity()!=null) { sql.append(" and a.severity=:severity"); args.put("severity",filters.severity().name()); }
        if (filters.serviceId()!=null) { sql.append(" and a.service_id=:service"); args.put("service",filters.serviceId()); }
        if (filters.source()!=null) { sql.append(" and a.source=:source"); args.put("source",filters.source().name()); }
        if (filters.acknowledged()!=null) sql.append(filters.acknowledged() ? " and a.acknowledged_at is not null" : " and a.acknowledged_at is null");
        if (filters.from()!=null) { sql.append(" and a.first_seen_at>=:start"); args.put("start",boundary(filters.from())); }
        if (filters.to()!=null) { sql.append(" and a.first_seen_at<:end"); args.put("end",boundary(filters.to())); }
        sql.append(" order by a.first_seen_at ").append(direction).append(",a.id ").append(direction)
                .append(" limit :limit offset :offset");
        var rows = db.sql(sql.toString()).params(args).param("limit",size+1).param("offset",page*size)
                .query((r,i)->view(r)).list();
        return slice(rows,page,size);
    }

    public Detail detail(UUID tenant, UUID id) {
        return db.sql(FIELDS + ",e.event_type,e.observed_at" + SERVICE + """
                 left join health_transition_events e on e.organization_id=a.organization_id
                     and e.service_id=a.service_id and e.id=a.opening_event_id
                 where a.organization_id=? and a.id=?
                """).params(tenant,id).query((r,i)->{
                    String type = r.getString("event_type");
                    return new Detail(view(r), type == null ? null :
                            new Opening(HealthTransitionEventType.valueOf(type),instant(r,"observed_at")));
                }).optional().orElseThrow(AlertManagement::missing);
    }

    public PageView<Occurrence> occurrences(UUID tenant, UUID id, int page, int size, String sort) {
        validatePage(page,size);
        String order = direction(sort,"observedAt");
        if (!db.sql("select exists(select 1 from alerts where organization_id=? and id=?)").params(tenant,id)
                .query(Boolean.class).single()) throw missing();
        var rows = db.sql("""
                select id,event_type,observed_at,http_status_code,error_type from alert_occurrences
                where organization_id=? and alert_id=? order by observed_at %s,id %s limit ? offset ?
                """.formatted(order,order)).params(tenant,id,size+1,page*size)
                .query((r,i)->new Occurrence(r.getObject("id",UUID.class),HealthTransitionEventType.valueOf(r.getString("event_type")),
                        instant(r,"observed_at"),r.getObject("http_status_code",Integer.class),r.getString("error_type"))).list();
        return slice(rows,page,size);
    }

    @Transactional
    public Detail acknowledge(MonitoringPrincipal actor, UUID id, boolean acknowledged) {
        UUID tenant = actor.organizationId();
        db.sql("select s.id" + SERVICE + " where a.organization_id=? and a.id=? for update of s")
                .params(tenant,id).query(UUID.class).optional().orElseThrow(AlertManagement::missing);
        var current = detail(tenant,id);
        if (current.alert().status()!=AlertStatus.FIRING)
            throw new Rejected(HttpStatus.CONFLICT,"Only firing alerts can change acknowledgement.");
        if (current.alert().acknowledged()==acknowledged) return current;
        db.sql("""
                update alerts set acknowledged_by=:actor, acknowledged_at=case when :ack then clock_timestamp() end,
                    updated_at=clock_timestamp(),version=version+1 where organization_id=:tenant and id=:id
                """).param("actor",acknowledged ? actor.userId() : null,java.sql.Types.OTHER)
                .param("ack",acknowledged).param("tenant",tenant).param("id",id).update();
        return detail(tenant,id);
    }

    private static AlertView view(ResultSet r) throws SQLException {
        String reason = r.getString("resolution_reason");
        var ack = instant(r,"acknowledged_at");
        return new AlertView(r.getObject("id",UUID.class),r.getObject("service_id",UUID.class),r.getString("service_name"),
                AlertSource.valueOf(r.getString("source")),AlertType.valueOf(r.getString("alert_type")),r.getString("title"),
                r.getString("description"),AlertSeverity.valueOf(r.getString("severity")),AlertStatus.valueOf(r.getString("status")),
                r.getLong("occurrence_count"),instant(r,"first_seen_at"),instant(r,"last_seen_at"),instant(r,"created_at"),
                instant(r,"updated_at"),instant(r,"resolved_at"),reason==null ? null : AlertResolutionReason.valueOf(reason),
                ack!=null,ack,r.getObject("acknowledged_by",UUID.class));
    }

    private static Instant instant(ResultSet r,String column) throws SQLException {
        var value = r.getObject(column,OffsetDateTime.class);
        return value==null ? null : value.toInstant();
    }

    private static OffsetDateTime boundary(Instant instant) {
        // Stored timestamps have microsecond precision. Round both half-open bounds up.
        int remainder = instant.getNano()%1000;
        return (remainder==0 ? instant : instant.plusNanos(1000-remainder)).atOffset(ZoneOffset.UTC);
    }

    private static void validateDate(Instant value) {
        if (value!=null && (value.isBefore(Instant.EPOCH) || value.isAfter(Instant.parse("9999-12-31T23:59:59.999999Z"))))
            throw invalid("Choose dates between 1970 and 9999.");
    }

    private static String direction(String sort,String field) {
        if (sort.equals(field+",desc")) return "desc";
        if (sort.equals(field+",asc")) return "asc";
        throw invalid("Unsupported sort field or direction.");
    }

    private static void validatePage(int page,int size) {
        if (page<0 || page>1000 || size<1 || size>100) throw invalid("Invalid page or page size.");
    }

    private static <T> PageView<T> slice(List<T> rows,int page,int size) {
        return new PageView<>(rows.subList(0,Math.min(size,rows.size())),page,size,rows.size()>size);
    }

    private static Rejected missing() { return new Rejected(HttpStatus.NOT_FOUND,"Alert not found."); }
    private static Rejected invalid(String message) { return new Rejected(HttpStatus.BAD_REQUEST,message); }
}
