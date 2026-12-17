package com.derli;

import java.util.TimeZone;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class DerliApplication {
    public static void main(String[] args) {
        // Belge tarihleri sunucunun değil Türkiye'nin gününe göre atılsın
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Istanbul"));
        SpringApplication.run(DerliApplication.class, args);
    }
}
