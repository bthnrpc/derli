package com.derli.common;

/** Vergi kimlik no (10 hane) ve TC kimlik no (11 hane) kontrol basamağı doğrulaması. */
public final class TaxNumber {
    private TaxNumber() {}

    public static boolean isValid(String no) {
        if (no == null || !no.matches("\\d{10,11}")) return false;
        int[] d = no.chars().map(c -> c - '0').toArray();
        return d.length == 10 ? vkn(d) : tckn(d);
    }

    private static boolean vkn(int[] d) {
        int sum = 0;
        for (int i = 0; i < 9; i++) {
            int t = (d[i] + 9 - i) % 10;
            int v = t * (1 << (9 - i)) % 9;
            sum += t != 0 && v == 0 ? 9 : v;
        }
        return (10 - sum % 10) % 10 == d[9];
    }

    private static boolean tckn(int[] d) {
        if (d[0] == 0) return false;
        int odd = d[0] + d[2] + d[4] + d[6] + d[8];
        int even = d[1] + d[3] + d[5] + d[7];
        return Math.floorMod(odd * 7 - even, 10) == d[9] && (odd + even + d[9]) % 10 == d[10];
    }
}
