package com.derli.customer;

import com.derli.common.BaseEntity;
import jakarta.persistence.Entity;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
public class Customer extends BaseEntity {
    private String title;
    private String taxNo;
    private String taxOffice;
    private String phone;
    private String email;
    private String city;
    private String address;
    private String note;
    /** GİB tevkifat kodu; hizmet ve sözleşme faturalarında varsayılan olarak uygulanır. Boşsa tevkifat yok. */
    private String withholdingCode;
    private int paymentDays = 30;
    /** Risk limiti. Boşsa sınırsız; aşımı engellemez, uyarır. */
    private BigDecimal creditLimit;
    private Long groupId;
    private String district;
    /** Muhasebe programındaki cari kodu. */
    private String accountingCode;
    private boolean active = true;
    /** Aynı sahibin firmalarını bir arada gösteren grup; cariyi etkilemez. */
    private Long firmGroupId;
    /** Edinme şekli (CUSTOMER_SOURCE) ve ona bağlı bilgiler: referans eden ya da müşteriyi kazandıran personel. */
    private Long sourceId;
    private Long referrerId;
    private String referrerName;
    private Long wonById;
    /** Firmanın müşteriyi günlük işte tanıdığı ad; resmî unvandan farklıysa yazılır, aramada kullanılır. */
    private String alias;
}
