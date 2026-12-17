package com.derli.contract;

/** Dönem kullanımı ve dahil adedi aşan kısım. Kullanılmayan dahil adet sonraki aya devretmez. */
public record MeterUsage(long used, long billable) {
    public static MeterUsage of(long from, long to, long included) {
        if (to < from) throw new IllegalArgumentException("Sayaç geriye gidemez: " + from + " -> " + to);
        long used = to - from;
        return new MeterUsage(used, Math.max(0, used - included));
    }
}
