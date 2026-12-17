package com.derli.device;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MeterReadingRepository extends JpaRepository<MeterReading, Long> {
    Optional<MeterReading> findTopByDeviceIdOrderByIdDesc(Long deviceId);
    List<MeterReading> findTop50ByDeviceIdOrderByIdDesc(Long deviceId);
}
