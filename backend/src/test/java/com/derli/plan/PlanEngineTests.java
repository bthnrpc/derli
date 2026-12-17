package com.derli.plan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.derli.plan.PlanData.*;
import com.derli.plan.PlanResult.Level;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.Test;

/** Rakamlar uydurmadır; formül, kullanıcının doğrulanmış yöntemiyle elle hesaplanıp karşılaştırılır. */
class PlanEngineTests {
    private static final LocalDate MONDAY = LocalDate.of(2026, 1, 5);
    private static final CalendarSpec EVERY_DAY = new CalendarSpec(8, Collections.nCopies(7, 8.0), false, List.of(), List.of(), List.of(), 45, 270);
    private static final CalendarSpec WEEKDAYS = new CalendarSpec(8, List.of(8., 8., 8., 8., 8., 0., 0.), false, List.of(), List.of(), List.of(), 45, 270);

    private static Member person(String key, String role, Period... periods) {
        return new Member(key, key, role, periods.length == 0 ? List.of(new Period(null, null, 1, 1)) : List.of(periods), List.of(), 0);
    }

    private static Item item(String key, Map<String, Double> effort, String... after) {
        return new Item(key, null, key, "e", null, List.of(after), effort, Map.of());
    }

    private static PlanData single(CalendarSpec cal, Params p, List<Member> members, double md) {
        return new PlanData(MONDAY, Flow.TEAM, cal, List.of(new Stage("is", "İş", List.of(), p)), List.of(new Team("e", "Ekip", members)),
                List.of(item("a", Map.of("is", md))));
    }

    private static double days(PlanData d) {
        return PlanEngine.calculate(d).items().getFirst().days();
    }

    /** Referans formül: A + max(B, F') x (1 - geçiş) + T x (1 - geçiş). */
    @Test
    void sabitEkipteFormulleAyniSonucuVerir() {
        Random rnd = new Random(7);
        for (int i = 0; i < 300; i++) {
            double[] md = {20 + rnd.nextInt(200), 20 + rnd.nextInt(200), 20 + rnd.nextInt(200), 5 + rnd.nextInt(60)};
            int[] n = {1 + rnd.nextInt(3), 1 + rnd.nextInt(3), 1 + rnd.nextInt(3), 1 + rnd.nextInt(2)};
            double[] k = {.7, .75 + rnd.nextInt(4) * .05, .85, .9}, risk = {.2, .1, .05, .05};
            double o1 = .5 + rnd.nextInt(4) * .1, o2 = .5, drag = .05;
            double[] dur = new double[4];
            for (int s = 0; s < 4; s++) dur[s] = md[s] / new double[] {1, 2 * k[s], 2 * k[s] + (2 * k[s] - 1) * (2 * k[s] - 1)}[n[s] - 1] * (1 + risk[s]);
            double dev = Math.max(dur[1], dur[2] * (1 + drag));
            if (dev * o1 > dur[0] || dur[3] * o2 > dev) continue; // formülün imkânsız kısalttığı durum ayrı testte
            double expected = dur[0] + dev * (1 - o1) + dur[3] * (1 - o2);

            String[] keys = {"a", "b", "f", "t"};
            List<Stage> stages = List.of(new Stage("a", "A", List.of(), new Params(k[0] * 2 - 1, risk[0], 0., 0.)),
                    new Stage("b", "B", List.of("a"), new Params(k[1] * 2 - 1, risk[1], o1, 0.)),
                    new Stage("f", "F", List.of("a"), new Params(k[2] * 2 - 1, risk[2], o1, drag)),
                    new Stage("t", "T", List.of("b", "f"), new Params(k[3] * 2 - 1, risk[3], o2, 0.)));
            List<Member> members = new ArrayList<>();
            Map<String, Double> effort = new HashMap<>();
            for (int s = 0; s < 4; s++) {
                effort.put(keys[s], md[s]);
                for (int j = 0; j < n[s]; j++) members.add(person(keys[s] + j, keys[s]));
            }
            for (CalendarSpec cal : List.of(EVERY_DAY, WEEKDAYS))
                assertThat(days(new PlanData(MONDAY, Flow.TEAM, cal, stages, List.of(new Team("e", "E", members)), List.of(item("x", effort)))))
                        .isCloseTo(expected, within(0.02));
        }
    }

    @Test
    void ortusmeOncekiAsamayaSigmazsaSurePlanlananinAltinaDusmez() {
        var stages = List.of(new Stage("a", "Analiz", List.of(), new Params(1., 0., 0., 0.)),
                new Stage("b", "Geliştirme", List.of("a"), new Params(1., 0., .8, 0.)));
        var r = PlanEngine.calculate(new PlanData(MONDAY, Flow.TEAM, EVERY_DAY, stages,
                List.of(new Team("e", "E", List.of(person("1", "a"), person("2", "b")))), List.of(item("x", Map.of("a", 10., "b", 50.)))));
        assertThat(r.items().getFirst().days()).isCloseTo(50, within(0.01)); // formül 10 + 10 = 20 derdi
        assertThat(r.findings()).anyMatch(f -> f.level() == Level.WARN && f.text().contains("%20'i sığıyor"));
    }

    @Test
    void eklenenKisininKatkisiGiderekAzalir() {
        assertThat(power(1, .7)).isEqualTo(1);
        assertThat(power(2, .7)).isCloseTo(1.7, within(1e-9));
        assertThat(power(3, .7)).isCloseTo(2.19, within(1e-9));
        // 10 kişiden 50 kişiye çıkmak neredeyse hiçbir şey değiştirmez
        assertThat(power(50, .7) / power(10, .7)).isLessThan(1.03);
        for (int n = 1; n < 20; n++) assertThat(power(n + 1, .4)).isGreaterThan(power(n, .4));
        assertThat(power(4, 1)).isEqualTo(4); // kayıpsız
        assertThat(power(4, 0)).isEqualTo(1); // ikinci kişi faydasız
        // Güçlüden zayıfa sayılır: 1 + 0,7 x 0,8
        assertThat(PlanEngine.teamPower(List.of(.7, 1.), .8)).isCloseTo(1.56, within(1e-9));
    }

    private static double power(int n, double decay) {
        return PlanEngine.teamPower(Collections.nCopies(n, 1.0), decay);
    }

    @Test
    void ekipZamanlaDegisinceGunGunHesaplanir() {
        LocalDate second = MONDAY.plusDays(10), third = MONDAY.plusDays(20);
        var p = new Params(.8, 0., 0., 0.);
        // 10 gün 1 kişi = 10; sonraki 10 gün 2 kişi = 18; kalan 12, tek kişiyle 12 gün
        var members = List.of(person("1", "is"), person("2", "is", new Period(second, third.minusDays(1), 1, 1)));
        assertThat(days(single(EVERY_DAY, p, members, 40))).isCloseTo(32, within(0.01));
        // Yarı zamanlı ve 0,5 güçte kişi günde 0,25 iş çıkarır
        assertThat(days(single(EVERY_DAY, p, List.of(person("1", "is", new Period(null, null, .5, .5))), 10))).isCloseTo(40, within(0.01));
    }

    @Test
    void takvimTatilIzinVeFazlaMesai() {
        var p = new Params(1., 0., 0., 0.);
        var one = List.of(person("1", "is"));
        assertThat(PlanEngine.calculate(single(WEEKDAYS, p, one, 5)).finish()).isEqualTo(LocalDate.of(2026, 1, 9));
        assertThat(PlanEngine.calculate(single(WEEKDAYS, p, one, 6)).finish()).isEqualTo(LocalDate.of(2026, 1, 12));

        var off = new CalendarSpec(8, WEEKDAYS.week(), false, List.of(new DayOff(LocalDate.of(2026, 1, 7), "Köprü", 1)), List.of(), List.of(), 45, 270);
        assertThat(PlanEngine.calculate(single(off, p, one, 5)).finish()).isEqualTo(LocalDate.of(2026, 1, 12));

        var leave = List.of(new Member("1", "1", "is", List.of(new Period(null, null, 1, 1)), List.of(new Range(MONDAY, MONDAY.plusDays(1))), 0));
        assertThat(PlanEngine.calculate(single(WEEKDAYS, p, leave, 5)).finish()).isEqualTo(LocalDate.of(2026, 1, 13));

        // Haftada 5 x 8 + 8 cumartesi = 48 saat; 45 üstü 3 saat fazla mesai
        var saturday = new CalendarSpec(8, WEEKDAYS.week(), false, List.of(), List.of(), List.of(new Overtime(MONDAY, MONDAY.plusDays(30), 0, 8, 0)), 45, 270);
        var r = PlanEngine.calculate(single(saturday, p, one, 12));
        assertThat(r.finish()).isEqualTo(LocalDate.of(2026, 1, 17));
        assertThat(r.members().getFirst().overtimeHours()).isCloseTo(6, within(0.01));

        var limit = new CalendarSpec(8, WEEKDAYS.week(), false, List.of(), List.of(), saturday.overtime(), 45, 5);
        assertThat(PlanEngine.calculate(single(limit, p, one, 12)).findings()).anyMatch(f -> f.level() == Level.ERROR && f.text().contains("fazla mesai"));
    }

    @Test
    void tarihiBelliOlmayanIzinYilaYayilir() {
        var p = new Params(1., 0., 0., 0.);
        var m = new Member("1", "1", "is", List.of(new Period(null, null, 1, 1)), List.of(), 73);
        // 365 günün 73'ü izin = %20 kayıp
        assertThat(days(single(EVERY_DAY, p, List.of(m), 80))).isCloseTo(100, within(0.01));
    }

    @Test
    void bagliIslerVeEkipSirasi() {
        var stage = List.of(new Stage("is", "İş", List.of(), new Params(1., 0., 0., 0.)));
        var two = List.of(new Team("e", "E", List.of(person("1", "is"))), new Team("g", "G", List.of(person("2", "is"))));
        var other = new Item("c", null, "c", "g", null, List.of("a"), Map.of("is", 2.), Map.of());
        var r = PlanEngine.calculate(new PlanData(MONDAY, Flow.TEAM, EVERY_DAY, stage, two, List.of(other, item("a", Map.of("is", 3.)), item("b", Map.of("is", 4.)))));
        assertThat(r.items()).extracting(PlanResult.ItemResult::key).containsExactly("c", "a", "b");
        assertThat(r.items().get(0).start()).isEqualTo(MONDAY.plusDays(3)); // a'yı bekler, b'yi beklemez
        assertThat(r.items().get(2).start()).isEqualTo(MONDAY.plusDays(3)); // aynı ekip a'yı bitirince

        var loop = PlanEngine.calculate(new PlanData(MONDAY, Flow.TEAM, EVERY_DAY, stage, two,
                List.of(item("a", Map.of("is", 1.), "b"), item("b", Map.of("is", 1.), "a"))));
        assertThat(loop.findings()).hasSize(2).allMatch(f -> f.level() == Level.ERROR);
    }

    @Test
    void rolBosaCikincaSonrakiIseGecerseDahaErkenBiter() {
        PlanData base = PlanDefaults.software(MONDAY);
        Map<String, Double> effort = Map.of("analiz", 20., "backend", 30., "frontend", 20., "test", 10.);
        List<Item> items = List.of(new Item("1", null, "1", "ekip-1", null, List.of(), effort, Map.of()), new Item("2", null, "2", "ekip-1", null, List.of(), effort, Map.of()));
        PlanData team = new PlanData(base.start(), Flow.TEAM, base.calendar(), base.stages(), base.teams(), items);
        var r = PlanEngine.calculate(team);
        assertThat(r.findings()).noneMatch(f -> f.level() == Level.ERROR);
        var tips = PlanAdvisor.suggest(team);
        assertThat(tips).isNotEmpty().isSortedAccordingTo(Comparator.comparingLong(PlanResult.Suggestion::gainDays).reversed());
        var flow = tips.stream().filter(t -> t.data().flow() == Flow.ROLE).findFirst().orElseThrow();
        assertThat(flow.finish()).isBefore(r.finish());
        var role = PlanEngine.calculate(flow.data());
        assertThat(role.findings()).as("aynı kişi iki işte olmamalı").noneMatch(f -> f.level() == Level.ERROR);
        // Önerinin söylediği tarih, denendiğinde çıkan tarihtir
        for (var t : tips) assertThat(PlanEngine.calculate(t.data()).finish()).isEqualTo(t.finish());
    }

    @Test
    void ekipteKisiYoksaAnlasilirHata() {
        var r = PlanEngine.calculate(single(WEEKDAYS, new Params(1., 0., 0., 0.), List.of(), 5));
        assertThat(r.finish()).isNull();
        assertThat(r.findings()).singleElement().satisfies(f -> assertThat(f.text()).contains("ekibinde kimse yok"));
    }

    @Test
    void resmiTatiller() {
        var days = Holidays.of(2027).stream().map(DayOff::date).toList();
        assertThat(days).contains(LocalDate.of(2027, 3, 8), LocalDate.of(2027, 3, 9), LocalDate.of(2027, 3, 11), LocalDate.of(2027, 5, 16), LocalDate.of(2027, 5, 19))
                .doesNotContain(LocalDate.of(2027, 3, 12));
        assertThat(Holidays.of(2026)).extracting(DayOff::date).contains(LocalDate.of(2026, 3, 20), LocalDate.of(2026, 5, 27));
    }
}
