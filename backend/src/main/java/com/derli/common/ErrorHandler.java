package com.derli.common;

import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ErrorHandler {
    public record ErrorBody(String message) {}

    @ExceptionHandler
    ResponseEntity<ErrorBody> api(ApiException e) {
        return body(e.getStatus(), e.getMessage());
    }

    @ExceptionHandler
    ResponseEntity<ErrorBody> invalid(MethodArgumentNotValidException e) {
        return body(HttpStatus.BAD_REQUEST, e.getBindingResult().getFieldErrors().stream()
                .map(f -> f.getField() + ": " + f.getDefaultMessage())
                .collect(Collectors.joining(", ")));
    }

    @ExceptionHandler
    ResponseEntity<ErrorBody> unreadable(HttpMessageNotReadableException e) {
        return body(HttpStatus.BAD_REQUEST, "Gönderilen veri okunamadı, alanları kontrol edin");
    }

    @ExceptionHandler
    ResponseEntity<ErrorBody> tooLarge(org.springframework.web.multipart.MaxUploadSizeExceededException e) {
        return body(HttpStatus.CONTENT_TOO_LARGE, "Dosya en fazla 25 MB olabilir");
    }

    @ExceptionHandler
    ResponseEntity<ErrorBody> stale(OptimisticLockingFailureException e) {
        return body(HttpStatus.CONFLICT, "Kayıt bu sırada başkası tarafından değiştirildi, sayfayı yenileyin");
    }

    @ExceptionHandler
    ResponseEntity<ErrorBody> conflict(DataIntegrityViolationException e) {
        return body(HttpStatus.CONFLICT, "Bu kayıt zaten var veya başka bir kayıtla çakışıyor");
    }

    private static ResponseEntity<ErrorBody> body(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(new ErrorBody(message));
    }
}
