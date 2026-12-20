package com.derli.device;

import com.derli.common.BaseEntity;
import com.derli.customer.Customer;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ManyToOne;
import java.time.LocalDate;
import lombok.Getter;
import lombok.Setter;

/** Müşterideki fiziksel cihaz (seri numarasıyla tekil). */
@Getter
@Setter
@Entity
public class Device extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY)
    private Customer customer;
    private String brand;
    private String model;
    private String serialNo;
    private boolean color;
    private String location;
    private LocalDate warrantyUntil;
    /** Periyodik bakım aralığı; boşsa takip edilmez. Bakım kaydı kapanınca sonraki tarih ilerler. */
    private Integer maintenanceMonths;
    private LocalDate nextMaintenanceOn;
    private boolean active = true;
    /** CUSTOMER: müşterinin kendi cihazı. RENTED: bizim, müşteride kirada. RETURNED: kiradan döndü, stoğa alındı. */
    private String ownership = "CUSTOMER";
    /** Kiralık cihazın stoktaki ürünü ve stoktan çıktığı maliyet (dönüşte aynı maliyetle girer). */
    private Long productId;
    private java.math.BigDecimal rentCost;
    /** Müşterinin hangi şubesinde durduğu; şubesi olmayan müşteride boş. */
    private Long siteId;
    /** SOLD: bizden satın alındı, OTHER: başka yerden alınmış, boş: belirtilmemiş. Kiralık cihaz ownership ile tutulur. */
    private String origin;
    private String boughtFrom;
    private Long saleId;

    public String label() {
        return brand + " " + model + " (" + serialNo + ")";
    }

    public void maintenanceDone(LocalDate on) {
        if (maintenanceMonths != null) nextMaintenanceOn = on.plusMonths(maintenanceMonths);
    }
}
