package com.derli.plan;

import com.derli.plan.PlanData.*;
import java.time.LocalDate;
import java.util.List;

/** Yeni planın başlangıç değerleri. Evrensel standart değildir; kullanıcı ekrandan değiştirir. */
public final class PlanDefaults {
    private PlanDefaults() {}

    static PlanData software(LocalDate start) {
        List<Stage> stages = List.of(
                new Stage("analiz", "Analiz", List.of(), new Params(0.4, 0.20, 0.0, 0.0)),
                new Stage("backend", "Backend", List.of("analiz"), new Params(0.7, 0.05, 0.6, 0.0)),
                new Stage("frontend", "Frontend", List.of("analiz"), new Params(0.7, 0.05, 0.6, 0.05)),
                new Stage("test", "Test", List.of("backend", "frontend"), new Params(0.8, 0.05, 0.5, 0.0)));
        List<Member> members = stages.stream().map(s -> new Member("k-" + s.key(), s.name() + " 1", s.key(),
                List.of(new Period(null, null, 1, 1)), List.of(), 14)).toList();
        return new PlanData(start, Flow.TEAM, calendar(), stages, List.of(new Team("ekip-1", "Ekip 1", members)), List.of());
    }

    /** Haftalık 45 saat ve yıllık 270 saat fazla mesai sınırı İş Kanunu'ndan; yıllık izin 14 gün, 1-5 yıl kıdemin alt sınırı. */
    public static CalendarSpec calendar() {
        return new CalendarSpec(8, List.of(8.0, 8.0, 8.0, 8.0, 8.0, 0.0, 0.0), true, List.of(), List.of(), List.of(), 45, 270);
    }
}
