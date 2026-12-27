package com.derli.common;

/**
 * Bir kayıtta olan ve başkalarının ilgilenebileceği olay (servis kaydı tamamlandı, fatura kesildi, tahsilat girildi).
 * Olayı yaşayan servis yalnızca bunu yayınlar; kimin dinlediğini bilmez. İlk dinleyen otomasyon kurallarıdır.
 * key: otomasyon kataloğundaki tetikleyicinin anahtarı ("servis.tamamlandi").
 */
public record Happened(String key, Long id) {}
