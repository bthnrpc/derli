package com.derli.dashboard;

import com.derli.customer.Balances;
import com.derli.security.AppUser;
import com.derli.security.CurrentUser;
import com.derli.service.TicketRepository;
import com.derli.settings.SettingsController;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;

/** Salt-okunur özetler ve seçim listeleri. Cari, fatura ve maliyet bilgisi teknisyene gönderilmez. */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class DashboardController {
    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final Balances balances;
    private final TicketRepository tickets;
    private final SettingsController settings;

    public record Dashboard(long open, long unassigned, long urgent, long waitingPart, List<DueMaintenance> maintenance, Office office) {}
    public record Office(long toInvoice, long draftInvoices, long contractsToBill, BigDecimal receivable, BigDecimal overdue,
                         List<LowStock> lowStock, long lowStockCount, List<DueCheque> cheques, List<MonthSales> sales,
                         long customers, long products, long plans) {}
    /** month: YYYY-AA; kesilmiş ve iptal edilmemiş faturaların KDV hariç toplamı. */
    public record MonthSales(String month, BigDecimal amount) {}
    public record DueMaintenance(Long deviceId, Long customerId, String customerTitle, String device, LocalDate dueOn) {}
    public record LowStock(Long id, String name, BigDecimal stockQty, BigDecimal minStock, BigDecimal suggested) {}
    public record DueCheque(Long id, String customerTitle, String serialNo, BigDecimal amount, LocalDate dueOn) {}
    public record Option(Long id, String label) {}
    public record DeviceOption(Long id, Long customerId, String label) {}
    public record ProductOption(Long id, String label, String unit, BigDecimal stockQty, BigDecimal salePrice) {}
    public record CodeOption(String code, String name, int tenths) {}

    @GetMapping("/dashboard")
    Dashboard dashboard() {
        AppUser me = currentUser.get();
        boolean tech = me.getRole() == AppUser.Role.TECHNICIAN;
        String active = "from ticket where status in ('OPEN','IN_PROGRESS','WAITING_PART')"
                + (tech ? " and (technician_id is null or technician_id = " + me.getId() + ")" : "");
        // Açık bakım kaydı olan cihaz listeden düşer
        List<DueMaintenance> maintenance = jdbc.sql("""
                select d.id as device_id, c.id as customer_id, c.title as customer_title,
                       d.brand || ' ' || d.model || ' (' || d.serial_no || ')' as device, d.next_maintenance_on as due_on
                from device d join customer c on c.id = d.customer_id
                where d.active and d.next_maintenance_on <= :until and not exists (
                  select 1 from ticket t where t.device_id = d.id and t.type = 'MAINTENANCE' and t.status in ('OPEN','IN_PROGRESS','WAITING_PART'))
                order by d.next_maintenance_on limit 10
                """).param("until", LocalDate.now().plusDays(settings.get().maintenanceNoticeDays())).query(DueMaintenance.class).list();
        return new Dashboard(count(active), count(active + " and technician_id is null"),
                count(active + " and priority = 'URGENT'"), count(active + " and status = 'WAITING_PART'"),
                maintenance, tech ? null : office());
    }

    private Office office() {
        long toInvoice = tickets.idsToInvoice().size();
        long contracts = jdbc.sql("""
                select count(*) from contract c where c.active and to_char(c.start_on, 'YYYY-MM') <= :m and to_char(c.end_on, 'YYYY-MM') >= :m
                  and not exists (select 1 from contract_period p where p.contract_id = c.id and not p.cancelled and p.period >= :m)
                """).param("m", YearMonth.now().toString()).query(Long.class).single();
        var all = balances.all().values();
        BigDecimal warn = settings.get().lowStockDefault();
        String lowSql = "from (select id, name, stock_qty, coalesce(min_stock, :warn) as min_stock, max_stock from product where active) p "
                + "where min_stock > 0 and stock_qty <= min_stock";
        List<LowStock> low = jdbc.sql("select id, name, stock_qty, min_stock, greatest(max_stock, min_stock) - stock_qty as suggested " + lowSql
                + " order by stock_qty / min_stock, name limit 10").param("warn", warn).query(LowStock.class).list();
        long lowCount = jdbc.sql("select count(*) " + lowSql).param("warn", warn).query(Long.class).single();
        List<MonthSales> sales = jdbc.sql("""
                select to_char(m, 'YYYY-MM') as month, coalesce(sum(i.net), 0) as amount
                from generate_series(date_trunc('month', cast(:today as date)) - interval '11 months', date_trunc('month', cast(:today as date)), interval '1 month') m
                left join invoice i on i.status = 'ISSUED' and date_trunc('month', i.issue_date) = m group by m order by m
                """).param("today", LocalDate.now()).query(MonthSales.class).list();
        List<DueCheque> cheques = jdbc.sql("""
                select q.id, c.title as customer_title, q.serial_no, q.amount, q.due_on from cheque q join customer c on c.id = q.customer_id
                where q.status in ('PORTFOLIO','DEPOSITED') and q.due_on <= :until order by q.due_on limit 10
                """).param("until", LocalDate.now().plusDays(settings.get().chequeNoticeDays())).query(DueCheque.class).list();
        return new Office(toInvoice, count("from invoice where status = 'DRAFT'"), contracts,
                all.stream().map(Balances.Balance::balance).filter(b -> b.signum() > 0).reduce(BigDecimal.ZERO, BigDecimal::add),
                all.stream().map(Balances.Balance::overdue).reduce(BigDecimal.ZERO, BigDecimal::add), low, lowCount, cheques, sales,
                count("from customer where active"), count("from product where active"), count("from plan where parent_id is null and not archived"));
    }

    private long count(String fromWhere) {
        return jdbc.sql("select count(*) " + fromWhere).query(Long.class).single();
    }

    @GetMapping("/lookup/customers")
    List<Option> customers() {
        return jdbc.sql("select id, title as label from customer where active order by tr_norm(title)").query(Option.class).list();
    }

    @GetMapping("/lookup/devices")
    List<DeviceOption> devices() {
        return jdbc.sql("""
                select id, customer_id, brand || ' ' || model || ' (' || serial_no || ')' as label
                from device where active order by 3
                """).query(DeviceOption.class).list();
    }

    @GetMapping("/lookup/products")
    List<ProductOption> products() {
        return jdbc.sql("""
                select id, sku || ' · ' || name as label, unit, stock_qty, sale_price from product where active order by tr_norm(name)
                """).query(ProductOption.class).list();
    }

    @GetMapping("/lookup/technicians")
    List<Option> technicians() {
        return jdbc.sql("select id, full_name as label from app_user where active order by (role <> 'TECHNICIAN'), full_name")
                .query(Option.class).list();
    }

    @GetMapping("/lookup/withholding-codes")
    List<CodeOption> withholdingCodes() {
        return jdbc.sql("select code, name, tenths from withholding_code order by code").query(CodeOption.class).list();
    }
}
