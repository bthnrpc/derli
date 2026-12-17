package com.derli.plan;

import static org.assertj.core.api.Assertions.assertThat;

import com.derli.plan.DetailData.*;
import com.derli.plan.PlanData.CalendarSpec;
import com.derli.plan.PlanData.Params;
import com.derli.plan.PlanData.Range;
import com.derli.plan.PlanResult.Level;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.Test;

class DetailEngineTests {
    private static final LocalDate MONDAY = LocalDate.of(2026, 1, 5);
    private static final CalendarSpec EVERY_DAY = new CalendarSpec(8, Collections.nCopies(7, 8.0), false, List.of(), List.of(), List.of(), 45, 5000);
    private static final long ANALIST = 1, YAZILIM = 2;
    private static final List<Stage> STAGES = List.of(new Stage("a", "Analiz", ANALIST, List.of(), new Params(.7, 0., 0., 0.)),
            new Stage("y", "Yazılım", YAZILIM, List.of("a"), new Params(.7, 0., 0., 0.)));

    private static Person person(String key, double power, long... teams) {
        return new Person(key, null, key, Arrays.stream(teams).mapToObj(t -> new Skill(t, power)).toList(), List.of(new Period(null, null, 1, 1)), List.of(), 0);
    }

    private static Item item(String key, double a, double y, String... after) {
        return new Item(key, null, key, null, List.of(after), List.of(), Map.of("a", a, "y", y));
    }

    private static DetailData plan(int crew, List<Person> people, Item... items) {
        return new DetailData(MONDAY, Priority.ORDER, crew, EVERY_DAY, STAGES, people, List.of(), List.of(items));
    }

    private static long days(DetailResult r) {
        return MONDAY.datesUntil(r.finish().plusDays(1)).count();
    }

    private static DetailResult.TaskResult task(DetailResult r, String item, String stage) {
        return r.items().stream().filter(i -> i.key().equals(item)).flatMap(i -> i.tasks().stream()).filter(t -> t.stage().equals(stage)).findFirst().orElseThrow();
    }

    @Test
    void herkesYalnizcaKendiEkibininIsiniAlir() {
        var r = DetailEngine.calculate(plan(1, List.of(person("ali", 1, ANALIST), person("can", 1, YAZILIM)), item("1", 3, 4), item("2", 3, 4)));
        for (var i : r.items())
            for (var t : i.tasks()) assertThat(t.people()).containsExactly(t.stage().equals("a") ? "ali" : "can");
        // Ali 1'i bitirince beklemeden 2'ye geçer: analiz 0-3, 3-6; yazılım 3-7, 7-11
        assertThat(task(r, "2", "a").start()).isEqualTo(MONDAY.plusDays(3));
        assertThat(days(r)).isEqualTo(11);
    }

    @Test
    void isiBosaCikanaVerirVeKimseIkiIsteBirdenOlmaz() {
        Random rnd = new Random(3);
        Item[] items = new Item[40];
        for (int i = 0; i < items.length; i++) items[i] = item("i" + i, 1 + rnd.nextInt(8), 1 + rnd.nextInt(10));
        var people = List.of(person("a1", 1, ANALIST), person("a2", .7, ANALIST), person("y1", 1, YAZILIM), person("y2", 1, YAZILIM), person("y3", .8, YAZILIM));
        DetailData d = plan(1, people, items);
        var r = DetailEngine.calculate(d);
        assertThat(r.items()).hasSize(40);
        for (Person p : people) {
            var mine = r.items().stream().flatMap(i -> i.tasks().stream()).filter(t -> t.people().contains(p.key()))
                    .sorted(Comparator.comparing(DetailResult.TaskResult::start).thenComparing(DetailResult.TaskResult::finish)).toList();
            assertThat(mine).isNotEmpty();
            for (int i = 1; i < mine.size(); i++) assertThat(mine.get(i).start()).isAfterOrEqualTo(mine.get(i - 1).finish());
        }
        for (var i : r.items()) assertThat(task(r, i.key(), "y").start()).isAfterOrEqualTo(task(r, i.key(), "a").finish());
        assertThat(DetailEngine.calculate(d)).isEqualTo(r); // aynı girdi, aynı sonuç
        assertThat(r.months().getLast().progress()).isEqualTo(1);
        assertThat(r.months()).allSatisfy(m -> assertThat(m.people().get("y")).isBetween(0.0, 3.0));
    }

    @Test
    void azalanKatkiVeEkipSiniri() {
        var two = List.of(person("y1", 1, YAZILIM), person("y2", 1, YAZILIM));
        assertThat(days(DetailEngine.calculate(plan(1, two, item("1", 0, 17))))).isEqualTo(17);
        assertThat(days(DetailEngine.calculate(plan(2, two, item("1", 0, 17))))).isEqualTo(10); // 1,7 kişilik güç
        // İki iş varsa aynı işe yığılmak yerine birer birer alırlar
        var r = DetailEngine.calculate(plan(2, two, item("1", 0, 10), item("2", 0, 10)));
        assertThat(days(r)).isEqualTo(10);
    }

    @Test
    void gecisKatsayisiKabaPlanlaAyniSonucuVerir() {
        var stages = List.of(STAGES.get(0), new Stage("y", "Yazılım", YAZILIM, List.of("a"), new Params(.7, 0., .6, 0.)));
        var d = new DetailData(MONDAY, Priority.ORDER, 1, EVERY_DAY, stages, List.of(person("a", 1, ANALIST), person("y", 1, YAZILIM)), List.of(), List.of(item("1", 20, 20)));
        var r = DetailEngine.calculate(d);
        assertThat(days(r)).isEqualTo(28); // 20 + 20 x 0,4
        assertThat(task(r, "1", "y").start()).isEqualTo(MONDAY.plusDays(8));
    }

    @Test
    void ayrilaninIsiniBaskasiDevralir() {
        var leaving = new Person("y1", null, "y1", List.of(new Skill(YAZILIM, 1)), List.of(new Period(null, MONDAY.plusDays(3), 1, 1)), List.of(), 0);
        var later = new Person("y2", null, "y2", List.of(new Skill(YAZILIM, 1)), List.of(new Period(MONDAY.plusDays(4), null, .5, 1)), List.of(), 0);
        var r = DetailEngine.calculate(plan(1, List.of(leaving, later), item("1", 0, 10)));
        assertThat(days(r)).isEqualTo(16); // 4 gün x 1 + 12 gün x 0,5
        assertThat(task(r, "1", "y").people()).containsExactly("y1", "y2");

        var shortLeave = new Person("y", null, "y", List.of(new Skill(YAZILIM, 1)), List.of(new Period(null, null, 1, 1)), List.of(new Range(MONDAY.plusDays(2), MONDAY.plusDays(3))), 0);
        assertThat(days(DetailEngine.calculate(plan(1, List.of(shortLeave), item("1", 0, 5))))).isEqualTo(7);
    }

    @Test
    void fazBagiSabitKisiVeOncelik() {
        var people = List.of(person("y1", 1, YAZILIM), person("y2", .5, YAZILIM));
        var g = List.of(new Group("f1", "Faz 1", List.of()), new Group("f2", "Faz 2", List.of("f1")));
        var i1 = new Item("1", "f1", "1", null, List.of(), List.of("y2"), Map.of("y", 4.));
        var i2 = new Item("2", "f2", "2", null, List.of(), List.of(), Map.of("y", 2.));
        var r = DetailEngine.calculate(new DetailData(MONDAY, Priority.ORDER, 1, EVERY_DAY, STAGES, people, g, List.of(i1, i2)));
        assertThat(task(r, "1", "y").people()).containsExactly("y2");
        assertThat(task(r, "2", "y").start()).isEqualTo(MONDAY.plusDays(8));
        assertThat(task(r, "2", "y").people()).containsExactly("y1"); // güçlü olan seçilir

        // Uzun işi sona bırakmak süreyi uzatır; LONGEST onu öne alır
        Item[] items = {item("a", 0, 3), item("b", 0, 3), item("c", 0, 6)};
        var same = List.of(person("y1", 1, YAZILIM), person("y2", 1, YAZILIM));
        DetailData order = plan(1, same, items);
        assertThat(days(DetailEngine.calculate(order))).isEqualTo(9);
        assertThat(days(DetailEngine.calculate(order.with(Priority.LONGEST, 1, EVERY_DAY, same, List.of())))).isEqualTo(6);
        var tips = DetailAdvisor.suggest(order, Map.of(YAZILIM, "Yazılım"));
        assertThat(tips).isNotEmpty().allSatisfy(t -> assertThat(DetailEngine.calculate(t.data()).finish()).isEqualTo(t.finish()));
    }

    @Test
    void yapilamayanIsAciklanir() {
        var none = DetailEngine.calculate(plan(1, List.of(person("a", 1, ANALIST)), item("1", 2, 3)));
        assertThat(none.findings()).anyMatch(f -> f.level() == Level.ERROR && f.text().equals("Yazılım için uygun kişi yok"));
        var loop = DetailEngine.calculate(plan(1, List.of(person("a", 1, ANALIST, YAZILIM)), item("1", 1, 1, "2"), item("2", 1, 1, "1")));
        assertThat(loop.finish()).isNull();
        assertThat(loop.findings()).filteredOn(f -> f.level() == Level.ERROR).hasSize(2);
    }
}
