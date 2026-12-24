package com.derli.service;

import com.derli.common.BranchScope;
import com.derli.common.Paging;
import com.derli.security.AppUser;
import com.derli.security.CurrentUser;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Servis kayıtlarının sayfalı listesi: arama, süzgeçler, sıralama, gruplama ve süzgeç sayıları sunucuda hesaplanır.
 * Teknisyen yalnızca kendi ve atanmamış kayıtları görür; şube kapsamı uygulanır.
 */
@RestController
@RequestMapping("/api/tickets")
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class TicketLists {
    private static final String FROM = " from ticket t join customer c on c.id = t.customer_id left join device d on d.id = t.device_id left join app_user u on u.id = t.technician_id";
    private static final String OPEN = "t.status not in ('COMPLETED','CANCELLED')";
    /** Tamamlanmış, faturalanmamış, cari servis olarak kapatılmamış ve kapsam dışı ücretli kalemi olan kayıt (TicketRepository.idsToInvoice ile aynı kural). */
    private static final String TO_INVOICE = """
            (t.status = 'COMPLETED' and t.invoice_id is null and not t.closed_unbilled and (
              (not t.labor_covered and t.labor_fee > 0) or
              (not t.labor_covered and t.labor_fee is null and t.labor_rate > 0 and exists (select 1 from work_log w where w.ticket_id = t.id)) or
              (not t.parts_covered and exists (select 1 from ticket_part p where p.ticket_id = t.id and p.unit_price > 0))))""";
    private static final Map<String, String> SORT = Map.of("no", "t.no", "customer", "tr_norm(c.title)", "type", "t.type_id", "tech", "u.full_name", "opened", "t.opened_at", "status", "t.status",
            // Sıradaki işler: önce aciller, sonra atanmamışlar, sonra en eski kayıt
            "queue", "(t.priority <> 'URGENT'), (t.technician_id is not null), t.id");
    /** Gruplama: anahtar → [grubun kimliği, grupların sırası]. */
    private static final Map<String, String[]> GROUP = Map.of("state", new String[] {"t.state_id", "(select s.sort from ticket_state s where s.id = t.state_id)"}, "where", new String[] {"t.custody", "t.custody"},
            "tech", new String[] {"t.technician_id", "u.full_name"}, "customer", new String[] {"t.customer_id", "tr_norm(c.title)"},
            "fault", new String[] {"t.fault_group_id", "(select x.name from definition x where x.id = t.fault_group_id)"});

    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final com.derli.security.Access access;

    @GetMapping("/page")
    Paging.Page<TicketController.TicketRow> page(@RequestParam Map<String, String> p, @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        AppUser me = currentUser.get();
        boolean tech = !access.has("servis.hepsi");
        Paging.Where base = base(p, me);
        Paging.Where full = base.copy();
        switch (p.getOrDefault("f", "ALL")) {
            case "ACTIVE" -> full.and(OPEN);
            case "MINE" -> full.and(OPEN + " and t.technician_id = :me", "me", me.getId());
            case "URGENT" -> full.and(OPEN + " and t.priority = 'URGENT'");
            case "UNASSIGNED" -> full.and(OPEN + " and t.technician_id is null");
            case "QUOTE" -> full.and(OPEN + " and t.quote_status = 'WAITING'");
            case "TO_INVOICE" -> full.and(tech ? "false" : TO_INVOICE);
            default -> { }
        }
        if (has(p, "state")) full.and(p.get("state").equals("0") ? "t.state_id is null" : "t.state_id = :state", "state", number(p.get("state")));
        if (has(p, "where")) full.and("t.custody = :custody", "custody", p.get("where"));
        if (has(p, "fault")) full.and(p.get("fault").equals("0") ? "t.fault_group_id is null" : "t.fault_group_id = :fault", "fault", number(p.get("fault")));
        Paging.extra(full, p, "t.id");

        String groupKey = p.get("group");
        String[] group = groupKey == null ? null : GROUP.get(groupKey);
        String extraGroup = Paging.extraExpr(groupKey, "t.id");
        String order = Paging.order(SORT, p.get("sort"), "true".equals(p.get("desc")), "t.id desc");
        if (group != null) order = group[1] + " nulls last, " + order;
        else if (extraGroup != null) order = extraGroup + " nulls last, " + order;

        List<TicketController.TicketRow> rows = full.bind(jdbc.sql("""
                select t.id, t.no, t.customer_id, c.title, t.device_id, case when d.id is not null then d.brand || ' ' || d.model || ' (' || d.serial_no || ')' end,
                       t.type, t.type_id, t.priority, t.status, t.complaint, t.technician_id, u.full_name, t.coverage, t.opened_at, t.completed_at, t.invoice_id is not null,
                       %s, t.place, t.custody, t.item_name, t.promised_on, t.received_at, t.quote_status, t.shelf, t.branch_id, t.stage_id, t.fault_group_id, t.state_id, t.labor_fee, t.closed_unbilled
                """.formatted(tech ? "false" : TO_INVOICE) + FROM + full.sql() + " order by " + order + " limit :limit offset :offset"))
                .param("limit", Paging.size(size)).param("offset", Paging.offset(page, size)).query(TicketLists::row).list();
        long total = full.bind(jdbc.sql("select count(*)" + FROM + full.sql())).query(Long.class).single();

        Map<String, Object> facets = new LinkedHashMap<>();
        if (!tech) facets.put("extra", Paging.extraValues(jdbc, "TICKET", rows.stream().map(TicketController.TicketRow::id).toList()));
        if (!Paging.first(page)) return new Paging.Page<>(rows, total, facets);
        // Süzgeç seçeneklerinin yanındaki sayılar: arama ve diğer süzgeçler uygulanmış, hazır süzgeç, durum ve yer uygulanmamış kayıtlar üzerinden
        facets.put("presets", base.bind(jdbc.sql("""
                select count(*) filter (where %1$s) as active, count(*) filter (where %1$s and t.technician_id = :me) as mine, count(*) filter (where %1$s and t.priority = 'URGENT') as urgent,
                       count(*) filter (where %1$s and t.technician_id is null) as unassigned, count(*) filter (where %1$s and t.quote_status = 'WAITING') as quote, count(*) filter (where %2$s) as to_invoice
                """.formatted(OPEN, tech ? "false" : TO_INVOICE) + FROM + base.sql())).param("me", me.getId())
                .query((rs, n) -> Map.of("ACTIVE", rs.getLong(1), "MINE", rs.getLong(2), "URGENT", rs.getLong(3), "UNASSIGNED", rs.getLong(4), "QUOTE", rs.getLong(5), "TO_INVOICE", rs.getLong(6))).single());
        facets.put("states", Paging.groups(jdbc, FROM, base, "t.state_id"));
        facets.put("where", Paging.groups(jdbc, FROM, base, "t.custody"));
        if (group != null) facets.put("groups", Paging.groups(jdbc, FROM, full, group[0]));
        else if (extraGroup != null) facets.put("groups", Paging.groups(jdbc, FROM, full, extraGroup));
        return new Paging.Page<>(rows, total, facets);
    }

    public record TechCount(String name, long count) {}
    public record Summary(Map<String, Long> byStatus, List<TechCount> openByTechnician) {}

    /** Ana ekrandaki pastalar için sayılar; kayıtların kendisi indirilmez. */
    @GetMapping("/summary")
    Summary summary() {
        Paging.Where w = base(Map.of(), currentUser.get());
        Map<String, Long> byStatus = new LinkedHashMap<>();
        w.bind(jdbc.sql("select t.status, count(*)" + FROM + w.sql() + " group by t.status")).query((rs, n) -> byStatus.put(rs.getString(1), rs.getLong(2))).list();
        Paging.Where open = w.copy().and(OPEN);
        return new Summary(byStatus, open.bind(jdbc.sql("select coalesce(u.full_name, 'Atanmamış') as name, count(*) as count" + FROM + open.sql() + " group by 1 order by 1")).query(TechCount.class).list());
    }

    /** Arama ve "her yerde geçerli" süzgeçler: metin, teknisyen, tür, tarih, müşteri, cihaz, firma grubu, açık işler ve görme yetkisi. */
    private Paging.Where base(Map<String, String> p, AppUser me) {
        Paging.Where w = new Paging.Where();
        if (!access.has("servis.hepsi")) w.and("t.technician_id is null or t.technician_id = :self", "self", me.getId());
        if (!BranchScope.all()) w.and("t.branch_id in (:branches)", "branches", BranchScope.ids());
        if (has(p, "q")) w.and(Paging.search("t.search", "c.search", "d.search"), "q", p.get("q").trim());
        if (has(p, "tech")) w.and(p.get("tech").equals("0") ? "t.technician_id is null" : "t.technician_id = :tech", "tech", number(p.get("tech")));
        if (has(p, "type")) w.and("t.type_id = :type", "type", number(p.get("type")));
        if (has(p, "from")) w.and("cast(t.opened_at as date) >= :from", "from", LocalDate.parse(p.get("from")));
        if (has(p, "to")) w.and("cast(t.opened_at as date) <= :to", "to", LocalDate.parse(p.get("to")));
        if (has(p, "customerId")) w.and("t.customer_id = :customer", "customer", number(p.get("customerId")));
        if (has(p, "deviceId")) w.and("t.device_id = :device", "device", number(p.get("deviceId")));
        if (has(p, "firmGroupId")) w.and("c.firm_group_id = :firm", "firm", number(p.get("firmGroupId")));
        // Pano ve atölye: açık işler ile henüz teslim edilmemiş, bizdeki cihazlar
        if ("true".equals(p.get("active"))) w.and(OPEN + " or t.custody in ('WORKSHOP','EXTERNAL')");
        return w;
    }

    private static boolean has(Map<String, String> p, String key) {
        return p.get(key) != null && !p.get(key).isBlank();
    }

    private static long number(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            throw com.derli.common.ApiException.rule("Süzgeç değeri geçersiz");
        }
    }

    private static TicketController.TicketRow row(ResultSet rs, int n) throws SQLException {
        return new TicketController.TicketRow(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getString(4), rs.getObject(5, Long.class), rs.getString(6),
                Ticket.Type.valueOf(rs.getString(7)), rs.getObject(8, Long.class), Ticket.Priority.valueOf(rs.getString(9)), Ticket.Status.valueOf(rs.getString(10)), rs.getString(11),
                rs.getObject(12, Long.class), rs.getString(13), Ticket.Coverage.valueOf(rs.getString(14)), instant(rs.getTimestamp(15)), instant(rs.getTimestamp(16)), rs.getBoolean(17), rs.getBoolean(18),
                Ticket.Place.valueOf(rs.getString(19)), Ticket.Custody.valueOf(rs.getString(20)), rs.getString(21), rs.getObject(22, LocalDate.class), instant(rs.getTimestamp(23)),
                Ticket.Quote.valueOf(rs.getString(24)), rs.getString(25), rs.getObject(26, Long.class), rs.getObject(27, Long.class), rs.getObject(28, Long.class), rs.getObject(29, Long.class), rs.getBigDecimal(30), rs.getBoolean(31));
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
