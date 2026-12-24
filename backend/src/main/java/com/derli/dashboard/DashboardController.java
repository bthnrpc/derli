package com.derli.dashboard;

import com.derli.customer.Balances;
import com.derli.security.Access;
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
    private final Access access;
    private final Balances balances;
    private final TicketRepository tickets;
    private final SettingsController settings;

    public record Dashboard(long open, long unassigned, long urgent, long waitingPart, List<DueMaintenance> maintenance, long myTasks, long myLateTasks, long inWorkshop, long toDeliver,
                            Office office) {}
    public record Office(long toInvoice, long draftInvoices, long contractsToBill, BigDecimal receivable, BigDecimal overdue, BigDecimal payable, BigDecimal cash, long expiringDocuments, long leaveRequests, long people,
                         List<LowStock> lowStock, long lowStockCount, List<DueCheque> cheques, List<MonthSales> sales,
                         long customers, long products, long plans, long projects) {
        /** Finans yetkisi olmayan ofis kullanıcısı para toplamlarını görmez. */
        Office withoutMoney() {
            return new Office(toInvoice, draftInvoices, contractsToBill, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, expiringDocuments, leaveRequests, people,
                    lowStock, lowStockCount, List.of(), List.of(), customers, products, plans, projects);
        }
    }
    /** month: YYYY-AA; kesilmiş ve iptal edilmemiş faturaların KDV hariç toplamı. */
    public record MonthSales(String month, BigDecimal amount) {}
    public record DueMaintenance(Long deviceId, Long customerId, String customerTitle, String device, LocalDate dueOn) {}
    public record LowStock(Long id, String name, BigDecimal stockQty, BigDecimal minStock, BigDecimal suggested) {}
    public record DueCheque(Long id, String customerTitle, String serialNo, BigDecimal amount, LocalDate dueOn) {}
    public record Option(Long id, String label) {}
    public record DeviceOption(Long id, Long customerId, String label) {}
    public record ProductOption(Long id, String label, String unit, BigDecimal stockQty, BigDecimal salePrice, int vatRate, boolean tracked, Long typeId) {}
    public record MentionOption(Long id, String username, String label) {}
    public record CodeOption(String code, String name, int tenths) {}

    @GetMapping("/dashboard")
    Dashboard dashboard() {
        AppUser me = currentUser.get();
        boolean tech = me.getRole() == AppUser.Role.TECHNICIAN || me.getRole() == AppUser.Role.MEMBER;
        boolean member = me.getRole() == AppUser.Role.MEMBER; // servis ve müşteri bilgisi görmez
        boolean noService = member || !access.can(Access.SERVIS);
        String here = com.derli.common.BranchScope.and("branch_id");
        String active = noService ? "from ticket where false" : "from ticket where status in ('OPEN','IN_PROGRESS','WAITING_PART')" + here
                + (tech ? " and (technician_id is null or technician_id = " + me.getId() + ")" : "");
        // Açık bakım kaydı olan cihaz listeden düşer
        List<DueMaintenance> maintenance = noService ? List.of() : jdbc.sql("""
                select d.id as device_id, c.id as customer_id, c.title as customer_title,
                       d.brand || ' ' || d.model || ' (' || d.serial_no || ')' as device, d.next_maintenance_on as due_on
                from device d join customer c on c.id = d.customer_id
                where d.active and d.next_maintenance_on <= :until and not exists (
                  select 1 from ticket t where t.device_id = d.id and t.type = 'MAINTENANCE' and t.status in ('OPEN','IN_PROGRESS','WAITING_PART'))
                order by d.next_maintenance_on limit 10
                """).param("until", LocalDate.now().plusDays(settings.get().maintenanceNoticeDays())).query(DueMaintenance.class).list();
        return new Dashboard(count(active), count(active + " and technician_id is null"),
                count(active + " and priority = 'URGENT'"), count(active + " and status = 'WAITING_PART'"),
                maintenance, count("from task_row where category <> 'DONE' and assignee_id = " + me.getId()),
                count("from task_row where category <> 'DONE' and due_on < current_date and assignee_id = " + me.getId()), noService ? 0 : count("from ticket where custody in ('WORKSHOP','EXTERNAL') and status not in ('COMPLETED','CANCELLED')" + here),
                noService ? 0 : count("from ticket where custody = 'WORKSHOP' and status in ('COMPLETED','CANCELLED')" + here), tech ? null : scoped(access.can(Access.FINANS) ? office() : office().withoutMoney()));
    }

    /** Stok yetkisi olmayan azalan stoğu görmez. */
    private Office scoped(Office o) {
        if (access.can(Access.STOK)) return o;
        return new Office(o.toInvoice(), o.draftInvoices(), o.contractsToBill(), o.receivable(), o.overdue(), o.payable(), o.cash(), o.expiringDocuments(), o.leaveRequests(), o.people(),
                List.of(), 0, o.cheques(), o.sales(), o.customers(), 0, o.plans(), o.projects());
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
                all.stream().map(Balances.Balance::overdue).reduce(BigDecimal.ZERO, BigDecimal::add),
                jdbc.sql("select coalesce(sum(credit - debit), 0) from supplier_entry").query(BigDecimal.class).single(),
                jdbc.sql("select coalesce(sum(e.amount), 0) from money_entry e join money_account a on a.id = e.account_id where true" + com.derli.common.BranchScope.and("a.branch_id")).query(BigDecimal.class).single(),
                jdbc.sql("select count(*) from person_document d join person p on p.id = d.person_id where p.active and d.valid_until <= :u").param("u", LocalDate.now().plusDays(settings.get().documentNoticeDays())).query(Long.class).single(),
                count("from leave_request where status = 'REQUESTED'"), count("from person where active"), low, lowCount, cheques, sales,
                count("from customer where active"), count("from product where active"), count("from plan where parent_id is null and not archived"), count("from project where status = 'ACTIVE'"));
    }

    private long count(String fromWhere) {
        return jdbc.sql("select count(*) " + fromWhere).query(Long.class).single();
    }

    @GetMapping("/lookup/customers")
    List<Option> customers() {
        // Bilinen adı olan müşteri seçim kutularında o adla da bulunur
        return jdbc.sql("select id, title || coalesce(' (' || alias || ')', '') as label from customer where active order by tr_norm(title)").query(Option.class).list();
    }

    public record SiteOption(Long id, Long customerId, String label) {}

    /** Müşteri şubeleri; cihaz ve satış formunda müşteri seçilince o müşterinin şubeleri çıkar. */
    @GetMapping("/lookup/customer-sites")
    List<SiteOption> customerSites() {
        return jdbc.sql("select id, customer_id, name as label from customer_site where active order by tr_norm(name)").query(SiteOption.class).list();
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
                select id, sku || ' · ' || name as label, unit, stock_qty, sale_price, vat_rate, tracked, type_id from product where active order by tr_norm(name)
                """).query(ProductOption.class).list();
    }

    @GetMapping("/lookup/technicians")
    List<Option> technicians() {
        return jdbc.sql("select id, full_name as label from app_user where active order by (role <> 'TECHNICIAN'), full_name")
                .query(Option.class).list();
    }

    /** Yorumda @ ile anılabilecek kişiler. */
    @GetMapping("/lookup/mentions")
    List<MentionOption> mentions() {
        return jdbc.sql("select id, username, full_name as label from app_user where active order by full_name").query(MentionOption.class).list();
    }

    @GetMapping("/lookup/withholding-codes")
    List<CodeOption> withholdingCodes() {
        return jdbc.sql("select code, name, tenths from withholding_code where active order by code").query(CodeOption.class).list();
    }
}
