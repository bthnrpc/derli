package com.derli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Yeni uygulamalar (24 Aralık 2026): fırsat takibi, abonelik, kiralama, satış noktası, yardım masası. */
@SpringBootTest(properties = {"derli.admin-password=test-sifre-1"})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class NewAppsTests {
    private static final AtomicInteger SEQ = new AtomicInteger(2500);
    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired com.derli.subscription.Nightly nightly;
    private int n;
    private final String today = LocalDate.now().toString();

    @BeforeEach
    void setUp() {
        n = SEQ.incrementAndGet();
    }

    @Test
    void firsatAsamalardanGecerKazanilir() throws Exception {
        String options = ok(get("/api/leads/options"), null);
        List<Integer> stages = JsonPath.read(options, "$.stages[*].id");
        assertThat(stages).hasSizeGreaterThanOrEqualTo(4);
        assertThat(send(post("/api/leads"), "{\"title\":\"Kimsesiz\"}").getStatus()).as("müşteri ya da ad şart").isEqualTo(422);
        String lead = ok(post("/api/leads"), "{\"title\":\"20 yazıcılık ihale " + n + "\",\"companyName\":\"Aday Firma " + n + "\",\"contactName\":\"Selin Hanım\",\"phone\":\"0555\",\"expectedAmount\":100000,\"probability\":40}");
        long id = num(lead, "$.lead.id");
        assertThat(JsonPath.<String>read(lead, "$.lead.no")).startsWith("FRS-");
        assertThat(JsonPath.<Integer>read(lead, "$.lead.stageId")).as("ilk aşamada açılır").isEqualTo(stages.get(0));
        assertThat(JsonPath.<String>read(lead, "$.lead.who")).isEqualTo("Aday Firma " + n);

        // Aşama ilerler; özet açık fırsatları aşamalara dağıtır, toplamda beklenen ve ağırlıklı gelir çıkar
        ok(put("/api/leads/" + id + "/stage"), "{\"stageId\":" + stages.get(2) + "}");
        String page = ok(get("/api/leads/page?q=ihale " + n), null);
        assertThat(JsonPath.<Integer>read(page, "$.total")).isEqualTo(1);
        assertThat(JsonPath.<Number>read(page, "$.facets.sums.expected").doubleValue()).isEqualTo(100000);
        assertThat(JsonPath.<Number>read(page, "$.facets.sums.weighted").doubleValue()).isEqualTo(40000);
        assertThat(JsonPath.<List<Integer>>read(page, "$.facets.stages[*].id")).containsExactly(stages.get(2));
        assertThat(JsonPath.<List<Integer>>read(ok(get("/api/leads/board"), null), "$[*].id")).contains((int) id);

        // Müşteriye çevrilir, teklif yazılıp bağlanır: teklifin tutarı beklenen tutar olur
        assertThat(send(put("/api/leads/" + id + "/sale"), "{\"saleId\":1}").getStatus()).as("müşterisi olmayan fırsata teklif bağlanmaz").isIn(404, 422);
        long customer = num(ok(post("/api/leads/" + id + "/customer"), null), "$.lead.customerId");
        assertThat(JsonPath.<String>read(ok(get("/api/customers/" + customer), null), "$.title")).isEqualTo("Aday Firma " + n);
        assertThat(send(post("/api/leads/" + id + "/customer"), null).getStatus()).isEqualTo(422);
        long quote = num(ok(post("/api/sales"), "{\"customerId\":" + customer + ",\"quote\":true,\"moveStock\":false,\"lines\":[{\"description\":\"Yazıcı\",\"qty\":20,\"unitPrice\":4500,\"vatRate\":20}]}"), "$.sale.id");
        String linked = ok(put("/api/leads/" + id + "/sale"), "{\"saleId\":" + quote + "}");
        assertThat(JsonPath.<String>read(linked, "$.saleNo")).startsWith("TKL-");
        assertThat(JsonPath.<Number>read(linked, "$.lead.expectedAmount").doubleValue()).isEqualTo(90000);

        // Kaybedilir (neden şart), yeniden açılır, kazanılır
        long reason = num(options, "$.reasons[0].id");
        assertThat(send(post("/api/leads/" + id + "/lost"), "{}").getStatus()).isIn(400, 422);
        assertThat(JsonPath.<String>read(ok(post("/api/leads/" + id + "/lost"), "{\"reasonId\":" + reason + "}"), "$.lead.status")).isEqualTo("LOST");
        assertThat(send(put("/api/leads/" + id + "/stage"), "{\"stageId\":" + stages.get(1) + "}").getStatus()).as("kapalı fırsatın aşaması değişmez").isEqualTo(422);
        ok(post("/api/leads/" + id + "/reopen"), null);
        String won = ok(post("/api/leads/" + id + "/won"), null);
        assertThat(JsonPath.<String>read(won, "$.lead.status")).isEqualTo("WON");
        assertThat(JsonPath.<Integer>read(won, "$.lead.probability")).isEqualTo(100);
        assertThat(JsonPath.<Integer>read(ok(get("/api/leads/page?f=kazanilan&q=ihale " + n), null), "$.total")).isEqualTo(1);
        assertThat(JsonPath.<List<String>>read(ok(get("/api/activity/LEAD/" + id), null), "$[*].message")).contains("Kazanıldı", "Fırsat açıldı");
    }

    @Test
    void abonelikDonemDonemSatisUretir() throws Exception {
        long customer = customer("Abone");
        LocalDate start = LocalDate.now().minusMonths(1).withDayOfMonth(1);
        String body = "{\"customerId\":" + customer + ",\"title\":\"Aylık bakım " + n + "\",\"periodMonths\":1,\"startDay\":\"" + start + "\",\"endDay\":\"" + start.plusMonths(2).minusDays(1)
                + "\",\"lines\":[{\"description\":\"Bakım hizmeti\",\"qty\":1,\"unitPrice\":1500,\"vatRate\":20}]}";
        String sub = ok(post("/api/subscriptions"), body);
        long id = num(sub, "$.subscription.id");
        assertThat(JsonPath.<String>read(sub, "$.subscription.no")).startsWith("ABN-");
        assertThat(JsonPath.<Boolean>read(sub, "$.subscription.due")).isTrue();
        String page = ok(get("/api/subscriptions/page?f=vadesi&customerId=" + customer), null);
        assertThat(JsonPath.<Integer>read(page, "$.total")).isEqualTo(1);
        assertThat(JsonPath.<Number>read(page, "$.facets.sums.monthly").doubleValue()).isGreaterThanOrEqualTo(1500);

        // İlk dönem: satış ve fatura taslağı doğar, sıradaki gün bir ay ilerler; borç fatura kesilince yazılır
        String first = ok(post("/api/subscriptions/" + id + "/bill"), "{}");
        assertThat(JsonPath.<String>read(first, "$.subscription.nextDay")).isEqualTo(start.plusMonths(1).toString());
        assertThat(JsonPath.<String>read(first, "$.periods[0].saleNo")).startsWith("STS-");
        long invoice = num(first, "$.periods[0].invoiceId");
        assertThat(balance(customer)).isZero();
        ok(post("/api/invoices/" + invoice + "/issue"), null);
        assertThat(balance(customer)).isEqualTo(1800);

        // İkinci dönem fatura taslağı olmadan: satış cari satış olarak kapatılabilir. Bitiş tarihi geçtiği için abonelik biter.
        String second = ok(post("/api/subscriptions/bill-due"), "{\"invoice\":false}");
        assertThat(JsonPath.<Integer>read(second, "$.count")).isGreaterThanOrEqualTo(1);
        String after = ok(get("/api/subscriptions/" + id), null);
        assertThat(JsonPath.<List<Object>>read(after, "$.periods")).hasSize(2);
        assertThat(JsonPath.<Object>read(after, "$.periods[0].invoiceId")).isNull();
        assertThat(JsonPath.<String>read(after, "$.subscription.status")).isEqualTo("ENDED");
        assertThat(send(post("/api/subscriptions/" + id + "/bill"), "{}").getStatus()).as("biten abonelik faturalanmaz").isEqualTo(422);

        // Dönemin satışı iptal edilirse o dönem yeniden faturalanır
        long period = num(after, "$.periods[0].id"), sale = num(after, "$.periods[0].saleId");
        assertThat(send(post("/api/subscriptions/periods/" + period + "/rebill"), "{}").getStatus()).isEqualTo(422);
        ok(post("/api/sales/" + sale + "/cancel"), null);
        String redone = ok(post("/api/subscriptions/periods/" + period + "/rebill"), "{}");
        assertThat(JsonPath.<List<Object>>read(redone, "$.periods")).hasSize(3);
        assertThat(JsonPath.<List<Boolean>>read(redone, "$.periods[*].redo")).doesNotContain(true);
    }

    @Test
    void kiralamaStoktanCikarDonerVeKirasiFaturalanir() throws Exception {
        long customer = customer("Kiracı");
        long product = product("KR", 30000);
        ok(post("/api/products/" + product + "/receive"), "{\"qty\":2,\"unitCost\":18000,\"note\":\"Açılış\"}");
        String body = "{\"customerId\":" + customer + ",\"productId\":" + product + ",\"qty\":1,\"serialNo\":\"SN-" + n + "\",\"startDay\":\"" + today + "\",\"dueDay\":\"" + LocalDate.now().plusMonths(12)
                + "\",\"periodMonths\":1,\"price\":2000,\"vatRate\":20,\"deposit\":5000}";
        String rental = ok(post("/api/rentals"), body);
        long id = num(rental, "$.rental.id");
        assertThat(JsonPath.<String>read(rental, "$.rental.no")).startsWith("KRL-");
        assertThat(stock(product)).as("kiradaki ürün satılabilir stokta değildir").isEqualTo(1);
        String page = ok(get("/api/rentals/page?customerId=" + customer), null);
        assertThat(JsonPath.<Number>read(page, "$.facets.sums.value").doubleValue()).isEqualTo(18000);
        assertThat(JsonPath.<Number>read(page, "$.facets.sums.monthly").doubleValue()).isEqualTo(2000);

        // Kirası abonelikle faturalanır; kira aboneliği abonelik listesinde değil kiralamada görünür
        long sub = num(rental, "$.rental.subscriptionId");
        assertThat(JsonPath.<Integer>read(ok(get("/api/subscriptions/page?f=hepsi&customerId=" + customer), null), "$.total")).isZero();
        String billed = ok(post("/api/subscriptions/" + sub + "/bill"), "{}");
        ok(post("/api/invoices/" + num(billed, "$.periods[0].invoiceId") + "/issue"), null);
        assertThat(balance(customer)).isEqualTo(2400);
        assertThat(stock(product)).as("kira faturası stoğa dokunmaz").isEqualTo(1);
        assertThat(send(post("/api/subscriptions/" + sub + "/end"), "{}").getStatus()).as("kira aboneliği elle bitirilmez").isEqualTo(422);

        // Geri alınınca stoğa döner, abonelik biter
        String back = ok(post("/api/rentals/" + id + "/return"), "{\"date\":\"" + today + "\",\"note\":\"Sağlam döndü\"}");
        assertThat(JsonPath.<String>read(back, "$.rental.status")).isEqualTo("RETURNED");
        assertThat(stock(product)).isEqualTo(2);
        assertThat(JsonPath.<String>read(ok(get("/api/subscriptions/" + sub), null), "$.subscription.status")).isEqualTo("ENDED");
        assertThat(send(post("/api/rentals/" + id + "/return"), "{\"date\":\"" + today + "\"}").getStatus()).isEqualTo(422);
        // Stok yetmezse kiraya verilmez; program öncesi kiralama stoğa dokunmadan girilir
        assertThat(send(post("/api/rentals"), body.replace("\"qty\":1", "\"qty\":5")).getStatus()).isEqualTo(422);
        ok(post("/api/rentals"), body.replace("\"deposit\":5000", "\"deposit\":5000,\"moveStock\":false"));
        assertThat(stock(product)).isEqualTo(2);
    }

    @Test
    void satisNoktasiSatarVeTahsilEder() throws Exception {
        long product = product("SN", 100);
        ok(post("/api/products/" + product + "/receive"), "{\"qty\":10,\"unitCost\":60,\"note\":\"Açılış\"}");
        long cash = definition("Nakit");
        double before = jdbc.sql("select coalesce(sum(amount), 0) from money_entry").query(Double.class).single();
        int already = JsonPath.<Integer>read(ok(get("/api/pos/day"), null), "$.count");

        // Fatura istenmeyen satış: cari satış olur, KDV yazılmaz; para kasaya girer, müşteri borçlu kalmaz
        String plain = ok(post("/api/pos/sales"), "{\"methodId\":" + cash + ",\"invoice\":false,\"lines\":[{\"productId\":" + product + ",\"qty\":2,\"unitPrice\":100,\"vatRate\":20}]}");
        assertThat(JsonPath.<Number>read(plain, "$.amount").doubleValue()).isEqualTo(200);
        assertThat(JsonPath.<String>read(plain, "$.customerTitle")).isEqualTo("Perakende müşteri");
        assertThat(JsonPath.<Object>read(plain, "$.invoiceId")).isNull();
        long walkin = num(ok(get("/api/pos/walkin"), null), "$.id");
        assertThat(stock(product)).isEqualTo(8);
        assertThat(JsonPath.<String>read(ok(get("/api/sales/" + num(plain, "$.saleId")), null), "$.sale.status")).isEqualTo("DONE");

        // Faturalı satış: fatura kesilir, tahsilat KDV'li tutardır ve faturayı kapatır
        long customer = customer("Tezgah");
        String billed = ok(post("/api/pos/sales"), "{\"customerId\":" + customer + ",\"methodId\":" + cash + ",\"invoice\":true,\"lines\":[{\"productId\":" + product + ",\"qty\":3,\"unitPrice\":100,\"vatRate\":20}]}");
        assertThat(JsonPath.<Number>read(billed, "$.amount").doubleValue()).isEqualTo(360);
        assertThat(JsonPath.<String>read(billed, "$.invoiceNo")).startsWith("FTR-");
        assertThat(JsonPath.<Number>read(ok(get("/api/invoices/" + num(billed, "$.invoiceId")), null), "$.openAmount").doubleValue()).isZero();
        assertThat(balance(customer)).isZero();
        assertThat(balance(walkin)).as("perakende müşteri borçlu kalmaz").isZero();
        assertThat(stock(product)).isEqualTo(5);
        assertThat(jdbc.sql("select coalesce(sum(amount), 0) from money_entry").query(Double.class).single()).isEqualTo(before + 560);

        String day = ok(get("/api/pos/day"), null);
        assertThat(JsonPath.<Integer>read(day, "$.count")).isEqualTo(already + 2);
        assertThat(JsonPath.<List<String>>read(day, "$.totals[*].method")).contains("Nakit");
        // Stok yetmezse satış yapılmaz, para da girmez
        assertThat(send(post("/api/pos/sales"), "{\"methodId\":" + cash + ",\"invoice\":false,\"lines\":[{\"productId\":" + product + ",\"qty\":50,\"unitPrice\":100,\"vatRate\":20}]}").getStatus()).isEqualTo(422);
        assertThat(jdbc.sql("select coalesce(sum(amount), 0) from money_entry").query(Double.class).single()).isEqualTo(before + 560);
    }

    @Test
    void yardimMasasiFormdanGelirCevaplanirCozulur() throws Exception {
        try {
            // Form kapalıyken dışarıdan talep alınmaz
            MockHttpServletResponse info = anon(get("/api/public/help/info"), null);
            assertThat(info.getStatus()).as(info.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
            assertThat(JsonPath.<Boolean>read(info.getContentAsString(), "$.open")).isFalse();
            String form = "{\"name\":\"Deniz Bey\",\"email\":\"deniz" + n + "@ornek.test\",\"subject\":\"Fatura gelmedi " + n + "\",\"body\":\"Geçen ayın faturası elime ulaşmadı.\"}";
            assertThat(anon(post("/api/public/help"), form).getStatus()).isEqualTo(404);
            ok(put("/api/help/settings"), "{\"slaHours\":8,\"publicForm\":true}");

            MockHttpServletResponse created = anon(post("/api/public/help"), form);
            assertThat(created.getStatus()).as(created.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
            String token = JsonPath.read(created.getContentAsString(), "$.token");
            assertThat(JsonPath.<String>read(created.getContentAsString(), "$.no")).startsWith("DST-");
            // Gizli alanı dolduran robot kayıt açamaz
            long count = jdbc.sql("select count(*) from help_request").query(Long.class).single();
            assertThat(anon(post("/api/public/help"), form.replace("\"name\"", "\"website\":\"http://spam\",\"name\"")).getStatus()).isEqualTo(200);
            assertThat(jdbc.sql("select count(*) from help_request").query(Long.class).single()).isEqualTo(count);

            String page = ok(get("/api/help/page?q=Fatura gelmedi " + n), null);
            assertThat(JsonPath.<Integer>read(page, "$.total")).isEqualTo(1);
            long id = num(page, "$.rows[0].id");
            assertThat(JsonPath.<Boolean>read(page, "$.rows[0].fromForm")).isTrue();
            assertThat(JsonPath.<String>read(page, "$.rows[0].who")).isEqualTo("Deniz Bey");

            // Ofis cevaplar: müşteri bekleniyor olur; müşteri izleme sayfasında görür (çalışanın adı görünmez) ve cevap yazınca talep yeniden açılır
            String replied = ok(post("/api/help/" + id + "/messages"), "{\"body\":\"Faturanızı yeniden gönderdik.\"}");
            assertThat(JsonPath.<String>read(replied, "$.request.status")).isEqualTo("WAITING");
            assertThat(JsonPath.<Object>read(replied, "$.firstReplyAt")).isNotNull();
            String seen = anon(get("/api/public/help/" + token), null).getContentAsString(StandardCharsets.UTF_8);
            assertThat(JsonPath.<List<String>>read(seen, "$.messages[*].body")).containsExactly("Geçen ayın faturası elime ulaşmadı.", "Faturanızı yeniden gönderdik.");
            assertThat(seen).doesNotContain("author");
            assertThat(anon(get("/api/public/help/yanlis-anahtar"), null).getStatus()).isEqualTo(404);
            assertThat(anon(post("/api/public/help/" + token + "/messages"), "{\"body\":\"Teşekkürler, ulaştı.\"}").getStatus()).isEqualTo(200);
            assertThat(JsonPath.<String>read(ok(get("/api/help/" + id), null), "$.request.status")).isEqualTo("OPEN");

            String solved = ok(post("/api/help/" + id + "/status"), "{\"status\":\"SOLVED\"}");
            assertThat(JsonPath.<Object>read(solved, "$.closedAt")).isNotNull();
            assertThat(JsonPath.<Integer>read(ok(get("/api/help/page?f=cozulen&q=Fatura gelmedi " + n), null), "$.total")).isEqualTo(1);

            // Ofisten açılan talep; süre hedefi geçince "geciken" sayılır
            long customer = customer("Destekli");
            long manual = num(ok(post("/api/help"), "{\"subject\":\"Toner siparişi " + n + "\",\"body\":\"Telefonla aradı.\",\"customerId\":" + customer + ",\"priority\":\"HIGH\"}"), "$.request.id");
            jdbc.sql("update help_request set due_at = now() - interval '1 hour' where id = :i").param("i", manual).update();
            String late = ok(get("/api/help/page?f=geciken&customerId=" + customer), null);
            assertThat(JsonPath.<Integer>read(late, "$.total")).isEqualTo(1);
            assertThat(JsonPath.<Boolean>read(late, "$.rows[0].late")).isTrue();
        } finally {
            ok(put("/api/help/settings"), "{\"slaHours\":24,\"publicForm\":false}");
        }
    }

    // ---- yardımcılar

    /** Gece işi: ayar açıksa vadesi gelen aboneliğin dönemini kendiliğinden faturalar; kapalıyken dokunmaz. */
    @Test
    void abonelikKendiligindenFaturalanir() throws Exception {
        long customer = customer("Gece abonesi");
        String body = "{\"customerId\":" + customer + ",\"title\":\"Gece bakımı " + n + "\",\"periodMonths\":1,\"startDay\":\"" + LocalDate.now().minusDays(3)
                + "\",\"lines\":[{\"description\":\"Bakım hizmeti\",\"qty\":1,\"unitPrice\":900,\"vatRate\":20}]}";
        long id = num(ok(post("/api/subscriptions"), body), "$.subscription.id");
        try {
            assertThat(JsonPath.<Boolean>read(ok(get("/api/subscriptions/settings"), null), "$.auto")).isFalse();
            nightly.run();
            assertThat(jdbc.sql("select count(*) from subscription_period where subscription_id = :s").param("s", id).query(Long.class).single()).as("ayar kapalıyken faturalanmaz").isZero();
            ok(put("/api/subscriptions/settings"), "{\"auto\":true}");
            nightly.run();
            assertThat(jdbc.sql("select count(*) from subscription_period where subscription_id = :s").param("s", id).query(Long.class).single()).isEqualTo(1);
            String sub = ok(get("/api/subscriptions/" + id), null);
            assertThat(JsonPath.<Boolean>read(sub, "$.subscription.due")).isFalse();
            assertThat(JsonPath.<String>read(sub, "$.subscription.nextDay")).isEqualTo(LocalDate.now().minusDays(3).plusMonths(1).toString());
            // Taslak fatura doğdu, borç henüz yazılmadı (taslağı kullanıcı keser)
            assertThat(jdbc.sql("select count(*) from invoice i join sale_order o on o.invoice_id = i.id join subscription_period p on p.sale_id = o.id where p.subscription_id = :s and i.status = 'DRAFT'").param("s", id).query(Long.class).single()).isEqualTo(1);
            assertThat(balance(customer)).isZero();
            nightly.run();
            assertThat(jdbc.sql("select count(*) from subscription_period where subscription_id = :s").param("s", id).query(Long.class).single()).as("vadesi gelmeyen yeniden faturalanmaz").isEqualTo(1);
        } finally {
            ok(put("/api/subscriptions/settings"), "{\"auto\":false}");
        }
    }

    /** Parçalı ödeme her parçayı kendi kasasına yazar; kasa sayımı açılış, nakit satış ve sayılan arasındaki farkı tutar. */
    @Test
    void satisNoktasiParcaliOdemeVeKasaSayimi() throws Exception {
        long product = product("PRC", 100);
        ok(post("/api/products/" + product + "/receive"), "{\"qty\":10,\"unitCost\":60,\"note\":\"Açılış\"}");
        long cash = definition("Nakit"), card = definition("Kredi kartı");
        boolean cashBox = jdbc.sql("select count(*) from definition d join money_account a on a.id = d.account_id where d.id = :c and a.kind = 'CASH'").param("c", cash).query(Long.class).single() > 0;
        String opened = ok(post("/api/pos/session/open"), "{\"openingCash\":500}");
        assertThat(JsonPath.<Number>read(opened, "$.expectedCash").doubleValue()).isEqualTo(500);
        assertThat(send(post("/api/pos/session/open"), "{\"openingCash\":0}").getStatus()).as("iki kasa birden açılmaz").isEqualTo(422);
        String lines = "\"lines\":[{\"productId\":" + product + ",\"qty\":3,\"unitPrice\":100,\"vatRate\":20}]";
        assertThat(send(post("/api/pos/sales"), "{\"invoice\":false," + lines + ",\"payments\":[{\"methodId\":" + cash + ",\"amount\":100},{\"methodId\":" + card + ",\"amount\":150}]}").getStatus()).as("toplam tutmuyor").isEqualTo(422);
        String sale = ok(post("/api/pos/sales"), "{\"invoice\":false," + lines + ",\"payments\":[{\"methodId\":" + cash + ",\"amount\":100},{\"methodId\":" + card + ",\"amount\":200}]}");
        assertThat(JsonPath.<String>read(sale, "$.method")).isEqualTo("Nakit + Kredi kartı");
        assertThat(JsonPath.<Number>read(sale, "$.amount").doubleValue()).isEqualTo(300);
        long saleId = num(sale, "$.saleId");
        assertThat(jdbc.sql("select count(*) from ledger_entry where link_kind = 'SALE' and link_id = :s and type = 'PAYMENT'").param("s", saleId).query(Long.class).single()).as("iki ayrı tahsilat").isEqualTo(2);
        String session = ok(get("/api/pos/session"), null);
        if (cashBox) {
            assertThat(JsonPath.<Number>read(session, "$.cashSales").doubleValue()).isEqualTo(100);
            assertThat(JsonPath.<Number>read(session, "$.expectedCash").doubleValue()).isEqualTo(600);
        }
        double expected = JsonPath.<Number>read(session, "$.expectedCash").doubleValue();
        String closed = ok(post("/api/pos/session/close"), "{\"countedCash\":" + (expected - 10) + ",\"note\":\"10 lira eksik\"}");
        assertThat(JsonPath.<Number>read(closed, "$.difference").doubleValue()).isEqualTo(-10);
        String day = ok(get("/api/pos/day"), null);
        assertThat(JsonPath.<List<String>>read(day, "$.sessions[*].note")).contains("10 lira eksik");
        assertThat(JsonPath.<List<String>>read(day, "$.totals[*].method")).contains("Nakit", "Kredi kartı");
        assertThat(send(post("/api/pos/session/close"), "{\"countedCash\":0}").getStatus()).as("açık kasa yok").isEqualTo(422);
    }

    private long customer(String title) throws Exception {
        return num(ok(post("/api/customers"), "{\"title\":\"" + title + " " + n + "\",\"withholdingCode\":null,\"paymentDays\":30,\"active\":true}"), "$.id");
    }

    private long product(String tag, int price) throws Exception {
        return num(ok(post("/api/products"), "{\"sku\":\"" + tag + n + "\",\"name\":\"Ürün " + tag + n + "\",\"typeId\":" + definition("Yedek parça") + ",\"unit\":\"Adet\",\"salePrice\":" + price + ",\"vatRate\":20,\"maxStock\":0,\"active\":true}"), "$.id");
    }

    private double balance(long customer) throws Exception {
        return JsonPath.<Number>read(ok(get("/api/customers/" + customer), null), "$.balance").doubleValue();
    }

    private double stock(long product) throws Exception {
        return JsonPath.<Number>read(ok(get("/api/products/" + product), null), "$.stockQty").doubleValue();
    }

    private long definition(String name) throws Exception {
        return ((Number) JsonPath.<List<Object>>read(ok(get("/api/lookup/definitions"), null), "$[?(@.name=='" + name + "')].id").get(0)).longValue();
    }

    private static long num(String json, String path) {
        return ((Number) JsonPath.read(json, path)).longValue();
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder req, String json) throws Exception {
        req.with(user("admin").roles("ADMIN")).with(csrf());
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        return mvc.perform(req).andReturn().getResponse();
    }

    /** Oturum açmamış ziyaretçi (herkese açık form). */
    private MockHttpServletResponse anon(MockHttpServletRequestBuilder req, String json) throws Exception {
        req.with(csrf());
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        return mvc.perform(req).andReturn().getResponse();
    }

    private String ok(MockHttpServletRequestBuilder req, String json) throws Exception {
        MockHttpServletResponse r = send(req, json);
        String body = r.getContentAsString(StandardCharsets.UTF_8);
        assertThat(r.getStatus()).as(body).isEqualTo(200);
        return body;
    }
}
