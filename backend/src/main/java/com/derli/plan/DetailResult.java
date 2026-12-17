package com.derli.plan;

import com.derli.plan.PlanResult.Finding;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public record DetailResult(LocalDate start, LocalDate finish, double totalEffort, int workDays, List<ItemResult> items,
                           List<PersonLoad> people, List<Month> months, List<Finding> findings) {
    /** people: aşama başına o ay ortalama kaç kişinin çalıştığı. progress: ay sonunda biten adam-gün oranı (0-1). */
    public record Month(String month, Map<String, Double> people, double progress) {}
    /** people: bu işte çalışan kişilerin anahtarları. */
    public record TaskResult(String stage, LocalDate start, LocalDate finish, List<String> people) {}
    public record ItemResult(String key, LocalDate start, LocalDate finish, List<TaskResult> tasks) {}
    public record PersonLoad(String key, double busy, double overtimeHours, int tasks) {}
    public record Suggestion(String text, LocalDate finish, long gainDays, DetailData data) {}
}
