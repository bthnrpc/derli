package com.derli.service;

import com.derli.collab.RecordAccess;
import com.derli.common.ApiException;
import com.derli.device.DeviceRepository;
import com.derli.security.AppUser;
import com.derli.security.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@RequiredArgsConstructor
class ServiceRecords {
    private final TicketService tickets;
    private final DeviceRepository devices;
    private final CurrentUser currentUser;

    @Bean
    RecordAccess ticketRecord() {
        return new RecordAccess() {
            @Override
            public String entity() {
                return "TICKET";
            }

            @Override
            public void read(Long id) {
                tickets.find(id);
            }

            @Override
            public boolean comments() {
                return true;
            }

            @Override
            public String title(Long id) {
                return tickets.find(id).getNo();
            }

            @Override
            public String link(Long id) {
                return "/servis/" + id;
            }

            @Override
            public Long typeId(Long id) {
                return tickets.find(id).getTypeId();
            }
        };
    }

    @Bean
    RecordAccess deviceRecord() {
        return new RecordAccess() {
            @Override
            public String entity() {
                return "DEVICE";
            }

            @Override
            public void read(Long id) {
                if (currentUser.get().getRole() == AppUser.Role.MEMBER || currentUser.isTechnician()) throw ApiException.forbidden();
                if (!devices.existsById(id)) throw ApiException.notFound("Cihaz");
            }

            @Override
            public boolean comments() {
                return true;
            }

            @Override
            public String title(Long id) {
                return devices.findById(id).map(d -> d.label()).orElse("Cihaz");
            }

            @Override
            public String link(Long id) {
                return "/cihazlar/" + id;
            }
        };
    }
}
