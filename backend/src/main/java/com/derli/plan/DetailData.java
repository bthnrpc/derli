package com.derli.plan;

import com.derli.plan.PlanData.CalendarSpec;
import com.derli.plan.PlanData.Params;
import com.derli.plan.PlanData.Range;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Detaylı planın girdisi. Kimin hangi işe gireceği girilmez, {@link DetailEngine} belirler. */
public record DetailData(@NotNull LocalDate start, @NotNull Priority priority,
                         /** Aynı işe aynı anda en fazla kaç kişi verilsin. */
                         @Min(1) @Max(20) int maxCrew,
                         @NotNull @Valid CalendarSpec calendar, @NotEmpty @Size(max = 12) List<@Valid Stage> stages,
                         @NotNull @Size(max = 300) List<@Valid Person> people, @NotNull @Size(max = 200) List<@Valid Group> groups,
                         @NotNull @Size(max = 2000) List<@Valid Item> items) {

    /** ORDER: listedeki sıra. LONGEST: arkasında en çok iş bekleyen önce. */
    public enum Priority { ORDER, LONGEST }

    /** teamId: bu aşamayı yalnızca bu ekiptekiler yapabilir. */
    public record Stage(@NotBlank @Size(max = 40) String key, @NotBlank @Size(max = 60) String name, Long teamId,
                        @NotNull @Size(max = 12) List<String> after, @NotNull @Valid Params params) {}

    public record Skill(@NotNull Long teamId, @DecimalMin("0.05") @DecimalMax("5") double power) {}

    /** personId doluysa ad, beceri ve izinler ortak listeden gelir; boşsa yalnızca bu planda denenen kişidir. */
    public record Person(@NotBlank @Size(max = 40) String key, Long personId, @NotBlank @Size(max = 120) String name,
                         @NotNull @Size(max = 30) List<@Valid Skill> skills, @NotEmpty @Size(max = 50) List<@Valid Period> periods,
                         @NotNull @Size(max = 200) List<@Valid Range> leaves, @Min(0) @Max(200) int annualLeaveDays) {
        double power(Long teamId) {
            return skills.stream().filter(s -> s.teamId().equals(teamId)).mapToDouble(Skill::power).max().orElse(0);
        }

        /** Çakışan dönemlerde sonra yazılan geçerlidir. */
        Period periodOn(LocalDate d) {
            for (int i = periods.size() - 1; i >= 0; i--) if (periods.get(i).covers(d)) return periods.get(i);
            return null;
        }

        double shareOn(LocalDate d) {
            Period p = leaves.stream().anyMatch(r -> r.covers(d)) ? null : periodOn(d);
            return p == null ? 0 : p.allocation();
        }
    }

    /** factor: kişinin kendi gücünün bu dönemdeki oranı (alışma süresi için). allocation: zamanının bu plana ayrılan oranı. */
    public record Period(LocalDate from, LocalDate to, @DecimalMin("0.05") @DecimalMax("2") double factor,
                         @DecimalMin("0.05") @DecimalMax("1") double allocation) {
        boolean covers(LocalDate d) {
            return (from == null || !d.isBefore(from)) && (to == null || !d.isAfter(to));
        }
    }

    public record Group(@NotBlank @Size(max = 40) String key, @NotBlank @Size(max = 200) String name, @NotNull @Size(max = 50) List<String> after) {}

    /** people: boşsa program seçer, doluysa yalnızca bu kişiler arasından seçer. */
    public record Item(@NotBlank @Size(max = 40) String key, String group, @NotBlank @Size(max = 200) String name, LocalDate notBefore,
                       @NotNull @Size(max = 50) List<String> after, @NotNull @Size(max = 50) List<String> people,
                       @NotNull Map<String, @NotNull @DecimalMin("0") @DecimalMax("100000") Double> effort) {}

    DetailData with(Priority p, int crew, CalendarSpec c, List<Person> who, List<Group> g) {
        return new DetailData(start, p, crew, c, stages, who, g, items);
    }
}
