package com.derli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Saha planlama, kullanıcının kurduğu rapor, banka hareketleri ve müşteri portalı. */
class FoundationTests extends Api {
    @Test
    void servisKaydiGuneVeTeknisyenePlanlanir() throws Exception {
        long customer = customer("Planlı müşteri");
        long admin = jdbc.sql("select id from app_user where username = 'admin'").query(Long.class).single();
        long ticket = num(ok(post("/api/tickets"), "{\"customerId\":" + customer + ",\"typeId\":" + definition("Arıza") + ",\"priority\":\"NORMAL\",\"complaint\":\"Kağıt sıkıştırıyor\"}"), "$.id");
        LocalDate day = LocalDate.now().plusDays(2);
        String board = ok(get("/api/tickets/plan?from=" + day.minusDays(3) + "&to=" + day.plusDays(3)), null);
        assertThat(JsonPath.<List<Integer>>read(board, "$.unplanned[*].id")).contains((int) ticket);
        assertThat(JsonPath.<List<Integer>>read(board, "$.planned[*].id")).doesNotContain((int) ticket);

        // Planlanınca teknisyen atanır, takvimde o güne düşer, geçmişe yazılır
        String planned = ok(put("/api/tickets/plan/" + ticket), "{\"technicianId\":" + admin + ",\"plannedOn\":\"" + day + "\",\"plannedAt\":\"10:30\"}");
        assertThat(JsonPath.<String>read(planned, "$.plannedOn")).isEqualTo(day.toString());
        assertThat(JsonPath.<String>read(planned, "$.plannedAt")).startsWith("10:30");
        board = ok(get("/api/tickets/plan?from=" + day + "&to=" + day), null);
        assertThat(JsonPath.<List<Integer>>read(board, "$.planned[?(@.technicianId==" + admin + ")].id")).contains((int) ticket);
        assertThat(JsonPath.<List<Integer>>read(board, "$.unplanned[*].id")).doesNotContain((int) ticket);
        assertThat(JsonPath.<Integer>read(ok(get("/api/tickets/" + ticket), null), "$.ticket.technicianId")).isEqualTo((int) admin);
        assertThat(ok(get("/api/activity/TICKET/" + ticket), null)).contains("Planlandı");

        // Plan kaldırılır: yeniden günü belli olmayanlara döner
        ok(put("/api/tickets/plan/" + ticket), "{\"technicianId\":" + admin + ",\"plannedOn\":null}");
        assertThat(JsonPath.<List<Integer>>read(ok(get("/api/tickets/plan?from=" + day + "&to=" + day), null), "$.unplanned[*].id")).contains((int) ticket);
        assertThat(send(get("/api/tickets/plan?from=" + day + "&to=" + day.plusDays(200)), null).getStatus()).isEqualTo(422);
    }

    @Test
    void raporSatirSutunVeOlcuyleKurulur() throws Exception {
        long a = customer("Rapor A"), b = customer("Rapor B");
        invoice(a, 1000);
        invoice(a, 500);
        invoice(b, 300);
        String sources = ok(get("/api/pivot/sources"), null);
        assertThat(JsonPath.<List<String>>read(sources, "$[*].key")).contains("satis", "fatura", "servis", "alis", "stok", "musteri");
        // Bugünün faturaları müşteriye göre: A 1500, B 300; büyükten küçüğe sıralanır
        String body = "{\"source\":\"fatura\",\"rows\":\"musteri\",\"measure\":\"net\",\"from\":\"" + today + "\",\"to\":\"" + today + "\",\"filters\":{}}";
        String r = ok(post("/api/pivot/run"), body);
        List<String> rows = JsonPath.read(r, "$.rows");
        int ia = rows.indexOf("Rapor A " + n), ib = rows.indexOf("Rapor B " + n);
        assertThat(ia).isGreaterThanOrEqualTo(0).isLessThan(ib);
        assertThat(JsonPath.<Number>read(r, "$.rowTotals[" + ia + "]").doubleValue()).isEqualTo(1500);
        assertThat(JsonPath.<Boolean>read(r, "$.money")).isTrue();
        // Sütun ve süzgeç: yalnız A, aya göre tek sütun
        String month = today.substring(0, 7);
        r = ok(post("/api/pivot/run"), "{\"source\":\"fatura\",\"rows\":\"musteri\",\"cols\":\"ay\",\"measure\":\"adet\",\"filters\":{\"musteri\":\"Rapor A " + n + "\"}}");
        assertThat(JsonPath.<List<String>>read(r, "$.rows")).containsExactly("Rapor A " + n);
        assertThat(JsonPath.<List<String>>read(r, "$.cols")).containsExactly(month);
        assertThat(JsonPath.<Number>read(r, "$.total").doubleValue()).isEqualTo(2);
        assertThat(JsonPath.<List<String>>read(ok(get("/api/pivot/values?source=fatura&dim=musteri"), null), "$")).contains("Rapor A " + n);
        // Bütün kaynakların her boyutu ve ölçüsü çalışır
        List<String> keys = JsonPath.read(sources, "$[*].key");
        for (String key : keys) {
            List<String> dims = JsonPath.read(sources, "$[?(@.key=='" + key + "')].dims[*].key"), measures = JsonPath.read(sources, "$[?(@.key=='" + key + "')].measures[*].key");
            for (String d : dims) ok(post("/api/pivot/run"), "{\"source\":\"" + key + "\",\"rows\":\"" + d + "\",\"measure\":\"" + measures.get(0) + "\"}");
            for (String m : measures) ok(post("/api/pivot/run"), "{\"source\":\"" + key + "\",\"rows\":\"" + dims.get(0) + "\",\"cols\":\"" + dims.get(dims.size() - 1) + "\",\"measure\":\"" + m + "\"}");
        }
        assertThat(send(post("/api/pivot/run"), "{\"source\":\"fatura\",\"rows\":\"olmayan\",\"measure\":\"net\"}").getStatus()).isEqualTo(422);
        // Rapor kaydedilir, listede görünür, silinir
        long saved = num(ok(post("/api/pivot/reports"), "{\"name\":\"Müşteriye göre ciro " + n + "\",\"shared\":true,\"spec\":\"{}\"}"), "$.id");
        assertThat(JsonPath.<List<Integer>>read(ok(get("/api/pivot/reports"), null), "$[*].id")).contains((int) saved);
        ok(delete("/api/pivot/reports/" + saved), null);
    }

    @Test
    void bankaHareketiTahsilataVeOdemeyeDoner() throws Exception {
        ok(post("/api/finance/accounts"), "{\"name\":\"Vadesiz " + n + "\",\"kind\":\"BANK\",\"active\":true,\"methodIds\":[]}");
        long account = jdbc.sql("select id from money_account where name = :n").param("n", "Vadesiz " + n).query(Long.class).single();
        long customer = customer("Çınar Hukuk");
        long supplier = supplier("Abc Toner");
        long invoice = invoice(customer, 1000);
        String rows = "{\"accountId\":" + account + ",\"rows\":[{\"day\":\"" + today + "\",\"amount\":1200,\"description\":\"GELEN HAVALE BILINMEYEN GONDEREN\"},"
                + "{\"day\":\"" + today + "\",\"amount\":350,\"description\":\"Gelen EFT ÇINAR HUKUK " + n + " LTD\"},{\"day\":\"" + today + "\",\"amount\":-2400,\"description\":\"Giden EFT abc toner " + n + "\"},"
                + "{\"day\":\"" + today + "\",\"amount\":-75.5,\"description\":\"Hesap işletim ücreti\"}]}";
        assertThat(num(ok(post("/api/finance/bank/import"), rows), "$.added")).isEqualTo(4);
        assertThat(num(ok(post("/api/finance/bank/import"), rows), "$.skipped")).as("aynı ekstre ikinci kez içe alınmaz").isEqualTo(4);

        String board = ok(get("/api/finance/bank?accountId=" + account), null);
        assertThat(num(board, "$.fresh")).isEqualTo(4);
        // Öneriler: tutarı aynı tek açık fatura; açıklamada adı geçen müşteri ve tedarikçi
        assertThat(JsonPath.<List<Integer>>read(board, "$.lines[?(@.amount==1200)].suggestion.invoiceId")).containsExactly((int) invoice);
        assertThat(JsonPath.<List<Integer>>read(board, "$.lines[?(@.amount==350)].suggestion.id")).containsExactly((int) customer);
        assertThat(JsonPath.<List<String>>read(board, "$.lines[?(@.amount==-2400)].suggestion.kind")).containsExactly("SUPPLIER");
        long l1 = ((Number) JsonPath.<List<Object>>read(board, "$.lines[?(@.amount==1200)].id").get(0)).longValue(), l2 = ((Number) JsonPath.<List<Object>>read(board, "$.lines[?(@.amount==-2400)].id").get(0)).longValue(),
                l3 = ((Number) JsonPath.<List<Object>>read(board, "$.lines[?(@.amount==-75.5)].id").get(0)).longValue(), l4 = ((Number) JsonPath.<List<Object>>read(board, "$.lines[?(@.amount==350)].id").get(0)).longValue();

        // Tahsilat faturayı kapatır, para satırın hesabına girer
        assertThat(balance(customer)).isEqualTo(1200);
        ok(post("/api/finance/bank/" + l1 + "/match"), "{\"kind\":\"CUSTOMER\",\"customerId\":" + customer + ",\"invoiceId\":" + invoice + "}");
        assertThat(balance(customer)).isZero();
        assertThat(dbl(ok(get("/api/invoices/" + invoice), null), "$.openAmount")).isZero();
        assertThat(send(post("/api/finance/bank/" + l1 + "/match"), "{\"kind\":\"OTHER\"}").getStatus()).as("işlenen satır yeniden işlenmez").isEqualTo(422);
        assertThat(send(post("/api/finance/bank/" + l2 + "/match"), "{\"kind\":\"CUSTOMER\",\"customerId\":" + customer + "}").getStatus()).as("giden para tahsilat olmaz").isEqualTo(422);
        // Tedarikçi ödemesi ve düz hareket
        ok(post("/api/finance/bank/" + l2 + "/match"), "{\"kind\":\"SUPPLIER\",\"supplierId\":" + supplier + "}");
        assertThat(dbl(ok(get("/api/suppliers/" + supplier), null), "$.balance")).isEqualTo(-2400);
        ok(post("/api/finance/bank/" + l3 + "/match"), "{\"kind\":\"OTHER\",\"title\":\"Banka masrafı\"}");
        ok(post("/api/finance/bank/" + l4 + "/ignore"), null);
        // Hesabın bakiyesi: +1200 - 2400 - 75,5
        assertThat(((Number) JsonPath.<List<Object>>read(ok(get("/api/finance/accounts"), null), "$[?(@.id==" + account + ")].balance").get(0)).doubleValue()).isEqualTo(-1275.5);
        board = ok(get("/api/finance/bank?accountId=" + account + "&f=eslesen"), null);
        assertThat(num(board, "$.matched")).isEqualTo(3);
        assertThat(num(board, "$.ignored")).isEqualTo(1);
        ok(post("/api/finance/bank/" + l4 + "/restore"), null);
        assertThat(num(ok(get("/api/finance/bank?accountId=" + account), null), "$.fresh")).isEqualTo(1);
    }

    @Test
    void musteriPortaldanGorurVeTeklifiOnaylar() throws Exception {
        ok(put("/api/modules/portal"), "{\"open\":true}");
        long customer = customer("Portal müşterisi"), other = customer("Başka müşteri");
        long invoice = invoice(customer, 1000);
        long foreign = invoice(other, 400);
        long quote = num(ok(post("/api/sales"), "{\"customerId\":" + customer + ",\"quote\":true,\"moveStock\":false,\"lines\":[{\"description\":\"Yazıcı\",\"qty\":2,\"unitPrice\":4500,\"vatRate\":20}]}"), "$.sale.id");
        assertThat(JsonPath.<Boolean>read(ok(get("/api/portal/customer/" + customer), null), "$.active")).isFalse();
        String url = JsonPath.read(ok(post("/api/portal/customer/" + customer), null), "$.url");
        String token = url.substring(url.lastIndexOf('/') + 1);
        assertThat(token).hasSizeGreaterThanOrEqualTo(40);
        String base = "/api/public/portal/" + token;

        // Müşteri oturum açmadan yalnızca kendi kayıtlarını görür
        String home = anon(get(base), null).getContentAsString(StandardCharsets.UTF_8);
        assertThat(JsonPath.<String>read(home, "$.customer")).isEqualTo("Portal müşterisi " + n);
        assertThat(dbl(home, "$.balance")).isEqualTo(1200);
        String invoices = anon(get(base + "/invoices"), null).getContentAsString(StandardCharsets.UTF_8);
        assertThat(JsonPath.<List<Integer>>read(invoices, "$[*].id")).containsExactly((int) invoice);
        assertThat(dbl(invoices, "$[0].open")).isEqualTo(1200);
        var pdf = anon(get(base + "/invoices/" + invoice + "/pdf"), null);
        assertThat(pdf.getStatus()).isEqualTo(200);
        assertThat(new String(pdf.getContentAsByteArray(), 0, 4, StandardCharsets.ISO_8859_1)).isEqualTo("%PDF");
        assertThat(anon(get(base + "/invoices/" + foreign + "/pdf"), null).getStatus()).as("başka müşterinin faturası açılmaz").isEqualTo(404);
        assertThat(JsonPath.<Number>read(anon(get(base + "/statement"), null).getContentAsString(StandardCharsets.UTF_8), "$.closing").doubleValue()).isEqualTo(1200);
        assertThat(anon(get(base + "/tickets"), null).getStatus()).isEqualTo(200);
        assertThat(anon(get("/api/public/portal/" + "0".repeat(48)), null).getStatus()).as("bilinmeyen bağlantı").isEqualTo(404);

        // Teklifi onaylar: teklif satışa dönmez, cevap satışta görünür ve ofise bildirim gider
        String quotes = anon(get(base + "/quotes"), null).getContentAsString(StandardCharsets.UTF_8);
        assertThat(JsonPath.<List<Integer>>read(quotes, "$[*].id")).containsExactly((int) quote);
        assertThat(anon(post(base + "/quotes/" + quote), "{\"accept\":true,\"note\":\"Pazartesi teslim olsun\"}").getStatus()).isEqualTo(200);
        String answer = ok(get("/api/portal/sale/" + quote), null);
        assertThat(JsonPath.<String>read(answer, "$.answer")).isEqualTo("ACCEPTED");
        assertThat(JsonPath.<String>read(ok(get("/api/sales/" + quote), null), "$.sale.status")).isEqualTo("QUOTE");
        assertThat(jdbc.sql("select count(*) from notification where link = :l").param("l", "/satislar/" + quote).query(Long.class).single()).isGreaterThanOrEqualTo(1);
        assertThat(anon(post(base + "/quotes/" + invoice), "{\"accept\":true}").getStatus()).isEqualTo(422);

        // Destek talebi müşteri kartına bağlı açılır
        assertThat(anon(post(base + "/help"), "{\"subject\":\"Fatura adresi\",\"body\":\"Adresimiz değişti\"}").getStatus()).isEqualTo(200);
        assertThat(jdbc.sql("select count(*) from help_request where customer_id = :c and subject = 'Fatura adresi'").param("c", customer).query(Long.class).single()).isEqualTo(1);

        // Yenilenince eski bağlantı çalışmaz; kapatılınca yenisi de
        String fresh = JsonPath.read(ok(post("/api/portal/customer/" + customer), null), "$.url");
        assertThat(anon(get(base), null).getStatus()).isEqualTo(404);
        String newBase = "/api/public/portal/" + fresh.substring(fresh.lastIndexOf('/') + 1);
        assertThat(anon(get(newBase), null).getStatus()).isEqualTo(200);
        ok(delete("/api/portal/customer/" + customer), null);
        assertThat(anon(get(newBase), null).getStatus()).isEqualTo(404);
        ok(put("/api/modules/portal"), "{\"open\":false}");
    }
}
