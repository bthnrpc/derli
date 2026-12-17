package com.derli.common;

import lombok.Getter;
import org.springframework.http.HttpStatus;

/** Kullanıcıya gösterilebilir Türkçe mesaj taşıyan iş kuralı hatası. */
@Getter
public class ApiException extends RuntimeException {
    private final HttpStatus status;

    public ApiException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public static ApiException rule(String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, message);
    }

    public static ApiException notFound(String what) {
        return new ApiException(HttpStatus.NOT_FOUND, what + " bulunamadı");
    }

    public static ApiException forbidden() {
        return new ApiException(HttpStatus.FORBIDDEN, "Bu işlem için yetkiniz yok");
    }
}
