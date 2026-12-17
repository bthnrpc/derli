package com.derli.plan;

import java.time.LocalDate;
import java.util.List;

public record PlanResult(LocalDate start, LocalDate finish, double totalEffort, int workDays, List<ItemResult> items,
                         List<MemberLoad> members, List<Finding> findings) {
    public enum Level { ERROR, WARN, INFO }

    /** days: aşamanın/işin çalışma takvimine göre sürdüğü iş günü. */
    public record StageResult(String stage, LocalDate start, LocalDate finish, double days) {}
    public record ItemResult(String key, LocalDate start, LocalDate finish, double days, List<StageResult> stages) {}
    /** busy: 0-1 doluluk. overtimeHours: haftalık sınırı aşan saat. */
    public record MemberLoad(String team, String member, double busy, double overtimeHours) {}
    /** item boşsa bulgu planın geneline aittir. */
    public record Finding(Level level, String item, String text) {}
    public record Suggestion(String text, LocalDate finish, long gainDays, PlanData data) {}
}
