package com.derli.staff;

import com.derli.common.ApiException;
import com.derli.settings.Definitions;
import com.derli.settings.SettingsController;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.sql.Types;
import java.time.LocalDate;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Organizasyon şeması, özlük belgeleri ve zimmet. Yalnızca ofis ve yönetici görür. */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
@Transactional
public class HrController {
    private final JdbcClient jdbc;
    private final Definitions definitions;
    private final SettingsController settings;

    public record Department(Long id, String name, Long parentId, Long managerId, String managerName) {}
    public record DepartmentInput(@NotBlank @Size(max = 120) String name, Long parentId, Long managerId) {}
    public record Document(Long id, Long personId, String personName, Long typeId, String typeName, String number, LocalDate validUntil, String note, boolean expiring) {}
    public record DocumentInput(@NotNull Long personId, @NotNull Long typeId, @Size(max = 80) String number, LocalDate validUntil, @Size(max = 300) String note) {}
    public record Asset(Long id, Long personId, String personName, String name, String serialNo, LocalDate givenOn, LocalDate returnedOn, String note) {}
    public record AssetInput(@NotNull Long personId, @NotBlank @Size(max = 200) String name, @Size(max = 80) String serialNo, @NotNull LocalDate givenOn, LocalDate returnedOn, @Size(max = 300) String note) {}

    @GetMapping("/departments")
    List<Department> departments() {
        return jdbc.sql("select d.id, d.name, d.parent_id, d.manager_id, p.name as manager_name from department d left join person p on p.id = d.manager_id order by tr_norm(d.name)").query(Department.class).list();
    }

    @PostMapping("/departments")
    void addDepartment(@Valid @RequestBody DepartmentInput in) {
        save("insert into department (name, parent_id, manager_id) values (:n, :p, :m)", null, in);
    }

    @PutMapping("/departments/{id}")
    void updateDepartment(@PathVariable Long id, @Valid @RequestBody DepartmentInput in) {
        Map<Long, Long> parent = new HashMap<>();
        departments().forEach(d -> parent.put(d.id(), d.parentId()));
        for (Long p = in.parentId(); p != null; p = parent.get(p)) if (p.equals(id)) throw ApiException.rule("Bölüm kendi altındaki bir bölüme bağlanamaz");
        save("update department set name = :n, parent_id = :p, manager_id = :m where id = :id", id, in);
    }

    private void save(String sql, Long id, DepartmentInput in) {
        if (in.parentId() != null && departments().stream().noneMatch(d -> d.id().equals(in.parentId()))) throw ApiException.notFound("Üst bölüm");
        if (in.managerId() != null) person(in.managerId());
        var q = jdbc.sql(sql).param("n", in.name().trim()).param("p", in.parentId(), Types.BIGINT).param("m", in.managerId(), Types.BIGINT);
        if (id != null) q = q.param("id", id);
        if (q.update() == 0) throw ApiException.notFound("Bölüm");
    }

    @DeleteMapping("/departments/{id}")
    void deleteDepartment(@PathVariable Long id) {
        if (jdbc.sql("select (select count(*) from person where department_id = :i) + (select count(*) from department where parent_id = :i)").param("i", id).query(Long.class).single() > 0)
            throw ApiException.rule("Bu bölümde çalışan veya alt bölüm var, önce taşıyın");
        if (jdbc.sql("delete from department where id = :i").param("i", id).update() == 0) throw ApiException.notFound("Bölüm");
    }

    @GetMapping("/hr/documents")
    List<Document> documents(@RequestParam(defaultValue = "0") long personId) {
        LocalDate until = LocalDate.now().plusDays(settings.get().documentNoticeDays());
        return jdbc.sql("""
                select d.id, d.person_id, p.name as person_name, d.type_id, t.name as type_name, d.number, d.valid_until, d.note, coalesce(d.valid_until <= :u and p.active, false) as expiring
                from person_document d join person p on p.id = d.person_id join definition t on t.id = d.type_id where :p = 0 or d.person_id = :p order by d.valid_until nulls last, d.id
                """).param("u", until).param("p", personId).query(Document.class).list();
    }

    @PostMapping("/hr/documents")
    void addDocument(@Valid @RequestBody DocumentInput in) {
        document("insert into person_document (person_id, type_id, number, valid_until, note) values (:p, :t, :n, :v, :o)", null, in);
    }

    @PutMapping("/hr/documents/{id}")
    void updateDocument(@PathVariable Long id, @Valid @RequestBody DocumentInput in) {
        document("update person_document set type_id = :t, number = :n, valid_until = :v, note = :o where id = :id and person_id = :p", id, in);
    }

    private void document(String sql, Long id, DocumentInput in) {
        person(in.personId());
        definitions.require(Definitions.Kind.DOCUMENT_TYPE, in.typeId(), "Belge türü");
        var q = jdbc.sql(sql).param("p", in.personId()).param("t", in.typeId()).param("n", in.number(), Types.VARCHAR).param("v", in.validUntil(), Types.DATE).param("o", in.note(), Types.VARCHAR);
        if (id != null) q = q.param("id", id);
        if (q.update() == 0) throw ApiException.notFound("Belge");
    }

    @DeleteMapping("/hr/documents/{id}")
    void deleteDocument(@PathVariable Long id) {
        if (jdbc.sql("delete from person_document where id = :i").param("i", id).update() == 0) throw ApiException.notFound("Belge");
    }

    @GetMapping("/hr/assets")
    List<Asset> assets(@RequestParam(defaultValue = "0") long personId) {
        return jdbc.sql("""
                select a.id, a.person_id, p.name as person_name, a.name, a.serial_no, a.given_on, a.returned_on, a.note from person_asset a join person p on p.id = a.person_id
                where :p = 0 or a.person_id = :p order by (a.returned_on is not null), a.given_on desc, a.id desc
                """).param("p", personId).query(Asset.class).list();
    }

    @PostMapping("/hr/assets")
    void addAsset(@Valid @RequestBody AssetInput in) {
        asset("insert into person_asset (person_id, name, serial_no, given_on, returned_on, note) values (:p, :n, :s, :g, :r, :o)", null, in);
    }

    @PutMapping("/hr/assets/{id}")
    void updateAsset(@PathVariable Long id, @Valid @RequestBody AssetInput in) {
        asset("update person_asset set name = :n, serial_no = :s, given_on = :g, returned_on = :r, note = :o where id = :id and person_id = :p", id, in);
    }

    private void asset(String sql, Long id, AssetInput in) {
        person(in.personId());
        if (in.returnedOn() != null && in.returnedOn().isBefore(in.givenOn())) throw ApiException.rule("Geri alma tarihi verilişten önce olamaz");
        var q = jdbc.sql(sql).param("p", in.personId()).param("n", in.name().trim()).param("s", in.serialNo(), Types.VARCHAR).param("g", in.givenOn()).param("r", in.returnedOn(), Types.DATE)
                .param("o", in.note(), Types.VARCHAR);
        if (id != null) q = q.param("id", id);
        if (q.update() == 0) throw ApiException.notFound("Zimmet");
    }

    private void person(Long id) {
        if (jdbc.sql("select count(*) from person where id = :i").param("i", id).query(Long.class).single() == 0) throw ApiException.notFound("Çalışan");
    }
}
