package com.derli.org;

import com.derli.common.ApiException;
import com.derli.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.sql.Types;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Şirketler ve şubeler. Okumak herkese açıktır (şube seçimi için), değiştirmek yalnızca yöneticiye. Kayıt silinmez, kapatılır. */
@RestController
@RequestMapping("/api/org")
@RequiredArgsConstructor
public class OrgController {
    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final BranchInterceptor branches;

    public record Branch(Long id, Long companyId, String name, boolean active) {}
    public record Company(Long id, String name, String taxNo, String taxOffice, String address, boolean active, List<Branch> branches) {}
    /** allowed: bu kullanıcının seçebileceği şubeler. */
    public record Org(List<Company> companies, List<Long> allowed) {}
    public record CompanyInput(@NotBlank @Size(max = 160) String name, @Size(max = 11) String taxNo, @Size(max = 80) String taxOffice, @Size(max = 400) String address, boolean active) {}
    public record BranchInput(@NotNull Long companyId, @NotBlank @Size(max = 120) String name, boolean active) {}
    private record CompanyRow(Long id, String name, String taxNo, String taxOffice, String address, boolean active) {}

    @GetMapping
    Org get() {
        List<Branch> all = jdbc.sql("select id, company_id, name, active from branch order by id").query(Branch.class).list();
        return new Org(jdbc.sql("select id, name, tax_no, tax_office, address, active from company order by id").query(CompanyRow.class).list().stream()
                .map(c -> new Company(c.id(), c.name(), c.taxNo(), c.taxOffice(), c.address(), c.active(), all.stream().filter(b -> b.companyId().equals(c.id())).toList())).toList(),
                branches.allowed(currentUser.get().getId()));
    }

    /** Yeni şirket ilk şubesiyle birlikte açılır; şubesiz şirket olmaz. */
    @PostMapping("/companies")
    Map<String, Long> createCompany(@Valid @RequestBody CompanyInput in) {
        Long id = company(jdbc.sql("insert into company (name, tax_no, tax_office, address, active) values (:n, :t, :o, :a, :x) returning id"), in).query(Long.class).single();
        jdbc.sql("insert into branch (company_id, name) values (:c, 'Merkez')").param("c", id).update();
        return Map.of("id", id);
    }

    @PutMapping("/companies/{id}")
    void updateCompany(@PathVariable long id, @Valid @RequestBody CompanyInput in) {
        if (!in.active()) keepOne("b.company_id <> " + id);
        if (company(jdbc.sql("update company set name = :n, tax_no = :t, tax_office = :o, address = :a, active = :x where id = :id"), in).param("id", id).update() == 0) throw ApiException.notFound("Şirket");
    }

    @PostMapping("/branches")
    Map<String, Long> createBranch(@Valid @RequestBody BranchInput in) {
        unique(in, 0);
        return Map.of("id", jdbc.sql("insert into branch (company_id, name, active) values (:c, :n, :a) returning id")
                .param("c", in.companyId()).param("n", in.name().trim()).param("a", in.active()).query(Long.class).single());
    }

    @PutMapping("/branches/{id}")
    void updateBranch(@PathVariable long id, @Valid @RequestBody BranchInput in) {
        unique(in, id);
        if (!in.active()) keepOne("b.id <> " + id);
        if (jdbc.sql("update branch set company_id = :c, name = :n, active = :a where id = :id").param("c", in.companyId()).param("n", in.name().trim()).param("a", in.active()).param("id", id).update() == 0)
            throw ApiException.notFound("Şube");
    }

    private JdbcClient.StatementSpec company(JdbcClient.StatementSpec sql, CompanyInput in) {
        return sql.param("n", in.name().trim()).param("t", blank(in.taxNo()), Types.VARCHAR).param("o", blank(in.taxOffice()), Types.VARCHAR).param("a", blank(in.address()), Types.VARCHAR).param("x", in.active());
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private void unique(BranchInput in, long except) {
        if (jdbc.sql("select count(*) from branch where company_id = :c and lower(name) = lower(:n) and id <> :id").param("c", in.companyId()).param("n", in.name().trim()).param("id", except).query(Long.class).single() > 0)
            throw ApiException.rule("Bu şirkette aynı adda bir şube var");
    }

    /** Kapatılan dışında açık bir şube kalmalı. */
    private void keepOne(String others) {
        if (jdbc.sql("select count(*) from branch b join company c on c.id = b.company_id where b.active and c.active and " + others).query(Long.class).single() == 0)
            throw ApiException.rule("En az bir şube açık kalmalı");
    }
}
