package com.derli.contract;

import com.derli.collab.RecordAccess;
import com.derli.common.ApiException;
import com.derli.security.AppUser;
import com.derli.security.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Sözleşmeye firmanın eklediği alanlar; hangi alanların görüneceğini sözleşmenin türü belirler. */
@Configuration
@RequiredArgsConstructor
class ContractRecords {
    private final ContractRepository contracts;
    private final CurrentUser currentUser;

    @Bean
    RecordAccess contractRecord() {
        return new RecordAccess() {
            @Override
            public String entity() {
                return "CONTRACT";
            }

            @Override
            public void read(Long id) {
                AppUser.Role role = currentUser.get().getRole();
                if (role != AppUser.Role.ADMIN && role != AppUser.Role.OFFICE) throw ApiException.forbidden();
                if (!contracts.existsById(id)) throw ApiException.notFound("Sözleşme");
            }

            @Override
            public boolean comments() {
                return true;
            }

            @Override
            public String title(Long id) {
                return "Sözleşme";
            }

            @Override
            public String link(Long id) {
                return "/sozlesmeler/" + id;
            }

            @Override
            public Long typeId(Long id) {
                return contracts.findById(id).map(Contract::getTypeId).orElse(null);
            }
        };
    }
}
