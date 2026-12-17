package com.derli.device;

import com.derli.common.ApiException;
import com.derli.security.CurrentUser;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
@RequiredArgsConstructor
public class MeterService {
    private final MeterReadingRepository readings;
    private final EntityManager em;
    private final CurrentUser currentUser;

    /** Sayaç geriye gidemez; hem rakam hem tarih son okumadan küçük olamaz. */
    public MeterReading add(Device device, LocalDate readOn, long bw, long color) {
        em.lock(device, LockModeType.PESSIMISTIC_WRITE);
        if (readOn.isAfter(LocalDate.now())) throw ApiException.rule("Sayaç okuma tarihi ileri bir tarih olamaz");
        if (!device.isColor() && color > 0) throw ApiException.rule("Bu cihaz renkli değil, renkli sayaç girilemez");
        readings.findTopByDeviceIdOrderByIdDesc(device.getId()).ifPresent(last -> {
            if (bw < last.getBw() || color < last.getColor())
                throw ApiException.rule("Sayaç son okumadan küçük olamaz (son: S/B %d, renkli %d)".formatted(
                        last.getBw(), last.getColor()));
            if (readOn.isBefore(last.getReadOn()))
                throw ApiException.rule("Okuma tarihi son okuma tarihinden (%s) önce olamaz".formatted(last.getReadOn()));
        });
        MeterReading r = new MeterReading();
        r.setDevice(device);
        r.setReadOn(readOn);
        r.setBw(bw);
        r.setColor(color);
        r.setCreatedBy(currentUser.get().getUsername());
        return readings.saveAndFlush(r);
    }
}
