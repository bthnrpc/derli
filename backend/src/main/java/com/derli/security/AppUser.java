package com.derli.security;

import com.derli.common.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
public class AppUser extends BaseEntity {
    public enum Role { ADMIN, OFFICE, TECHNICIAN, MEMBER }

    private String username;
    private String passwordHash;
    private String fullName;
    @Enumerated(EnumType.STRING)
    private Role role;
    private boolean active = true;
    /** Yöneticinin tanımladığı rol; boşsa türün hazır yetkisi geçerlidir. role her zaman bu rolün türüdür. */
    private Long accessRoleId;
}
