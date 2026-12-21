package com.derli.common;

import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Yıl bazlı, boşluksuz belge numarası. İşlem geri alınırsa numara da geri alınır. */
@Component
@RequiredArgsConstructor
public class DocumentNumbers {
    private final JdbcClient jdbc;

    @Transactional(propagation = Propagation.MANDATORY)
    public String next(String kind) {
        return next(kind, LocalDate.now().getYear());
    }

    /** Geçmiş tarihli belge (eski kayıtların aktarımı) kendi yılının sırasından numara alır; bu yılın numaralarını tüketmez. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String next(String kind, int year) {
        long no = jdbc.sql("""
                insert into document_counter (kind, year, last_no) values (:kind, :year, 1)
                on conflict (kind, year) do update set last_no = document_counter.last_no + 1
                returning last_no
                """).param("kind", kind).param("year", year).query(Long.class).single();
        return "%s-%d-%05d".formatted(kind, year, no);
    }
}
