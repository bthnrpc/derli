package com.derli.plan;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Planın bütün girdisi. Hiçbir katsayı koda gömülü değildir; hepsi buradan gelir.
 * Oranlar 0-1 arası tutulur, ekranda yüzde gösterilir.
 */
public record PlanData(
        @NotNull LocalDate start,
        @NotNull Flow flow,
        @NotNull @Valid CalendarSpec calendar,
        @NotEmpty @Size(max = 12) List<@Valid Stage> stages,
        @NotNull @Size(max = 50) List<@Valid Team> teams,
        @NotNull @Size(max = 1000) List<@Valid Item> items) {

    /** TEAM: ekip işi tümüyle bitirip sonrakine geçer. ROLE: boşa çıkan rol sonraki işe başlar. */
    public enum Flow { TEAM, ROLE }

    /** Boş bırakılan alan bir üst seviyeden (aşama varsayılanı) gelir. */
    public record Params(
            /** Aynı işe eklenen her kişinin katkısı, bir öncekinin katkısının ne kadarı (1 = hiç azalmaz). */
            @DecimalMin("0") @DecimalMax("1") Double decay,
            /** Aşamanın genelde ne kadar uzadığı. */
            @DecimalMin("0") @DecimalMax("5") Double risk,
            /** Bu aşamanın ne kadarı önceki aşama sürerken yapılabilir. */
            @DecimalMin("0") @DecimalMax("1") Double overlap,
            /** Paralel yürüyen diğer aşamayı beklerken kaybedilen oran. */
            @DecimalMin("0") @DecimalMax("5") Double drag) {

        Params over(Params base) {
            return new Params(decay != null ? decay : base.decay,
                    risk != null ? risk : base.risk, overlap != null ? overlap : base.overlap, drag != null ? drag : base.drag);
        }
    }

    public record Stage(@NotBlank @Size(max = 40) String key, @NotBlank @Size(max = 60) String name,
                        @NotNull @Size(max = 12) List<String> after, @NotNull @Valid Params params) {}

    public record Team(@NotBlank @Size(max = 40) String key, @NotBlank @Size(max = 80) String name,
                       @NotNull @Size(max = 100) List<@Valid Member> members) {}

    /** Kişinin rolü bir aşamanın anahtarıdır. */
    public record Member(@NotBlank @Size(max = 40) String key, @NotBlank @Size(max = 80) String name, @NotBlank String role,
                         @NotEmpty @Size(max = 50) List<@Valid Period> periods, @NotNull @Size(max = 100) List<@Valid Range> leaves,
                         @Min(0) @Max(200) int annualLeaveDays) {}

    /** Kişinin ekipte olduğu dönem. power: 1 = standart kişi. allocation: zamanının bu plana ayrılan oranı. */
    public record Period(LocalDate from, LocalDate to, @DecimalMin("0.05") @DecimalMax("5") double power,
                         @DecimalMin("0.05") @DecimalMax("1") double allocation) {
        boolean covers(LocalDate d) {
            return (from == null || !d.isBefore(from)) && (to == null || !d.isAfter(to));
        }
    }

    public record Range(@NotNull LocalDate from, @NotNull LocalDate to) {
        boolean covers(LocalDate d) {
            return !d.isBefore(from) && !d.isAfter(to);
        }
    }

    public record Item(@NotBlank @Size(max = 40) String key, @Size(max = 60) String group, @NotBlank @Size(max = 200) String name,
                       String team, LocalDate notBefore, @NotNull @Size(max = 50) List<String> after,
                       @NotNull Map<String, @NotNull @DecimalMin("0") @DecimalMax("100000") Double> effort,
                       @NotNull Map<String, @Valid Params> overrides) {}

    /** week: pazartesiden pazara günlük çalışma saati. */
    public record CalendarSpec(@DecimalMin("1") @DecimalMax("24") double hoursPerManDay,
                               @NotNull @Size(min = 7, max = 7) List<@NotNull @DecimalMin("0") @DecimalMax("24") Double> week,
                               boolean officialHolidays, @NotNull @Size(max = 500) List<@Valid DayOff> extraDaysOff,
                               @NotNull @Size(max = 500) List<LocalDate> workedHolidays,
                               @NotNull @Size(max = 100) List<@Valid Overtime> overtime,
                               @DecimalMin("1") @DecimalMax("168") double weeklyLimitHours,
                               @DecimalMin("0") @DecimalMax("5000") double yearlyOvertimeLimit) {}

    /** part: günün tatil olan kısmı; 1 tam gün, 0,5 yarım gün. */
    public record DayOff(@NotNull LocalDate date, @Size(max = 80) String name, @DecimalMin("0.1") @DecimalMax("1") double part) {}

    /** Belirli tarihler arasında normal haftaya eklenen çalışma saatleri. */
    public record Overtime(@NotNull LocalDate from, @NotNull LocalDate to, @DecimalMin("0") @DecimalMax("12") double weekdayExtra,
                           @DecimalMin("0") @DecimalMax("16") double saturday, @DecimalMin("0") @DecimalMax("16") double sunday) {}
}
