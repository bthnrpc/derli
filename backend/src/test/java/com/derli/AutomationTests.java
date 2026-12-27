package com.derli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.derli.automation.Automation;
import com.jayway.jsonpath.JsonPath;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Otomasyon kuralları: zamana bağlı kural bir kayıt için bir kez çalışır, olaya bağlı kural olduğu anda çalışır. */
class AutomationTests extends Api {
    @Autowired Automation automation;

    @Test
    void butunTetikleyicilerinSorgusuCalisir() {
        for (Automation.Trigger t : Automation.TRIGGERS) {
            var q = jdbc.sql(t.sql());
            if (t.sql().contains(":days")) q = q.param("days", 3);
            if (t.sql().contains(":id")) q = q.param("id", -1L);
            assertThat(q.query(Automation.Hit.class).list()).as(t.key()).isNotNull();
        }
    }

    @Test
    void vadesiGecenFaturaBirKezBildirilir() throws Exception {
        long customer = customer("Geciken");
        long invoice = invoice(customer, 1000);
        long fresh = invoice(customer, 500);
        jdbc.sql("update invoice set due_date = current_date - 10 where id = :i").param("i", invoice).update();
        String rule = ok(post("/api/automation/rules"), "{\"name\":\"Gecikti " + n + "\",\"triggerKey\":\"fatura.gecikti\",\"days\":7,\"action\":\"NOTIFY\",\"target\":\"ADMINS\",\"message\":\"{belge} gecikti, kalan {tutar} ({musteri})\"}");
        long id = num(rule, "$.id");

        // Önizleme: vadesi 10 gün geçen görünür, vadesi gelmemiş olan görünmez
        String preview = ok(get("/api/automation/rules/" + id + "/preview"), null);
        assertThat(JsonPath.<List<Integer>>read(preview, "$.rows[*].id")).contains((int) invoice).doesNotContain((int) fresh);

        long before = notices("/faturalar/" + invoice);
        assertThat(num(ok(post("/api/automation/rules/" + id + "/run"), null), "$.done")).isGreaterThanOrEqualTo(1);
        assertThat(notices("/faturalar/" + invoice)).isEqualTo(before + 1);
        assertThat(jdbc.sql("select message from notification where link = :l order by id desc limit 1").param("l", "/faturalar/" + invoice).query(String.class).single()).contains("1.200,00 ₺").contains("Geciken " + n);

        // Aynı fatura için ikinci kez çalışmaz; sabah işi de yinelemez
        automation.runAll();
        assertThat(notices("/faturalar/" + invoice)).isEqualTo(before + 1);
        assertThat(JsonPath.<List<Integer>>read(ok(get("/api/automation/rules/" + id + "/preview"), null), "$.rows[*].id")).doesNotContain((int) invoice);
        assertThat(JsonPath.<List<Integer>>read(ok(get("/api/automation/rules/" + id + "/log"), null), "$[*].entityId")).contains((int) invoice);

        // Tahsil edilen fatura artık gecikmiş sayılmaz: yineleme açık olsa da çalışmaz
        ok(put("/api/automation/rules/" + id), "{\"name\":\"Gecikti " + n + "\",\"triggerKey\":\"fatura.gecikti\",\"days\":7,\"action\":\"NOTIFY\",\"target\":\"ADMINS\",\"message\":\"{belge}\",\"repeatDays\":1}");
        ok(post("/api/customers/" + customer + "/payments"), "{\"amount\":1200,\"methodId\":" + definition("Havale/EFT") + ",\"date\":\"" + today + "\",\"linkKind\":\"INVOICE\",\"linkId\":" + invoice + "}");
        jdbc.sql("update automation_log set created_at = now() - interval '3 days' where rule_id = :r").param("r", id).update();
        assertThat(JsonPath.<List<Integer>>read(ok(get("/api/automation/rules/" + id + "/preview"), null), "$.rows[*].id")).doesNotContain((int) invoice);
        ok(delete("/api/automation/rules/" + id), null);
    }

    @Test
    void olayOlduguAndaKuralCalisir() throws Exception {
        long id = num(ok(post("/api/automation/rules"), "{\"name\":\"Tahsilat " + n + "\",\"triggerKey\":\"tahsilat.girildi\",\"action\":\"NOTIFY\",\"target\":\"ADMINS\",\"message\":\"{musteri} {tutar} ödedi\"}"), "$.id");
        long mailRule = num(ok(post("/api/automation/rules"), "{\"name\":\"Teşekkür " + n + "\",\"triggerKey\":\"tahsilat.girildi\",\"action\":\"EMAIL_CUSTOMER\",\"subject\":\"Ödemeniz alındı\",\"message\":\"Sayın {musteri}\"}"), "$.id");
        long customer = customer("Ödeyen");
        ok(post("/api/customers/" + customer + "/payments"), "{\"amount\":250,\"methodId\":" + definition("Havale/EFT") + ",\"date\":\"" + today + "\"}");
        assertThat(jdbc.sql("select count(*) from notification where message = :m").param("m", "Ödeyen " + n + " 250,00 ₺ ödedi").query(Long.class).single()).isGreaterThanOrEqualTo(1);
        // E-posta adresi olmayan müşteriye gönderilmez, nedeni kaydedilir; asıl işlem (tahsilat) bozulmaz
        assertThat(JsonPath.<String>read(ok(get("/api/automation/rules/" + mailRule + "/log"), null), "$[0].result")).contains("E-posta adresi yok");
        assertThat(balance(customer)).isEqualTo(-250);
        // Kapalı kural çalışmaz; olaya bağlı kural elle çalıştırılmaz
        ok(put("/api/automation/rules/" + id), "{\"name\":\"Tahsilat " + n + "\",\"triggerKey\":\"tahsilat.girildi\",\"action\":\"NOTIFY\",\"target\":\"ADMINS\",\"message\":\"{musteri} {tutar} ödedi\",\"active\":false}");
        ok(post("/api/customers/" + customer + "/payments"), "{\"amount\":250,\"methodId\":" + definition("Havale/EFT") + ",\"date\":\"" + today + "\"}");
        assertThat(JsonPath.<List<Object>>read(ok(get("/api/automation/rules/" + id + "/log"), null), "$")).hasSize(1);
        assertThat(send(post("/api/automation/rules/" + id + "/run"), null).getStatus()).isEqualTo(422);
        assertThat(send(post("/api/automation/rules"), "{\"name\":\"x\",\"triggerKey\":\"stok.azaldi\",\"action\":\"EMAIL_CUSTOMER\",\"message\":\"x\"}").getStatus()).isEqualTo(422);
        ok(delete("/api/automation/rules/" + id), null);
        ok(delete("/api/automation/rules/" + mailRule), null);
    }

    private long notices(String link) {
        return jdbc.sql("select count(*) from notification where link = :l").param("l", link).query(Long.class).single();
    }
}
