package com.derli.cheque;

import com.derli.common.ApiException;
import com.derli.customer.CustomerRepository;
import com.derli.customer.LedgerEntry;
import com.derli.customer.LedgerService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/cheques")
@RequiredArgsConstructor
@Transactional
public class ChequeController {
    private final ChequeRepository cheques;
    private final CustomerRepository customers;
    private final LedgerService ledger;
    private final com.derli.customer.Balances balances;
    private final com.derli.collab.Activity activity;
    private final com.derli.finance.MoneyService money;

    public record ChequeInput(@NotNull Long customerId, @NotNull Cheque.Kind kind, @NotBlank @Size(max = 60) String serialNo,
                              @Size(max = 120) String bank, @Size(max = 200) String drawer,
                              @NotNull @Positive @Digits(integer = 13, fraction = 2) BigDecimal amount,
                              @NotNull @PastOrPresent LocalDate receivedOn, @NotNull LocalDate dueOn, @Size(max = 500) String note,
                              @jakarta.validation.constraints.Pattern(regexp = "INVOICE|SALE|TICKET") String linkKind, Long linkId) {}
    public record MoveInput(@NotNull Cheque.Status status, @Size(max = 200) String endorsedTo, Long accountId) {}
    public record ChequeDto(Long id, Long customerId, String customerTitle, Cheque.Kind kind, String serialNo, String bank,
                            String drawer, BigDecimal amount, LocalDate receivedOn, LocalDate dueOn, Cheque.Status status,
                            String endorsedTo, String note, Set<Cheque.Status> next, Long branchId) {
        static ChequeDto of(Cheque c) {
            return new ChequeDto(c.getId(), c.getCustomer().getId(), c.getCustomer().getTitle(), c.getKind(), c.getSerialNo(),
                    c.getBank(), c.getDrawer(), c.getAmount(), c.getReceivedOn(), c.getDueOn(), c.getStatus(),
                    c.getEndorsedTo(), c.getNote(), c.getStatus().next(), c.getBranchId());
        }
    }

    @GetMapping
    List<ChequeDto> list(@RequestParam(defaultValue = "0") long customerId) {
        return cheques.list(customerId).stream().filter(c -> com.derli.common.BranchScope.sees(c.getBranchId())).map(ChequeDto::of).toList();
    }

    /** Alınan çek portföye girer ve müşterinin borcundan düşer. */
    @PostMapping
    ChequeDto receive(@Valid @RequestBody ChequeInput in) {
        Cheque c = new Cheque();
        c.setCustomer(customers.findById(in.customerId()).orElseThrow(() -> ApiException.notFound("Müşteri")));
        c.setKind(in.kind());
        c.setSerialNo(in.serialNo().trim());
        c.setBank(in.bank());
        c.setDrawer(in.drawer());
        c.setAmount(in.amount());
        c.setReceivedOn(in.receivedOn());
        c.setDueOn(in.dueOn());
        c.setNote(in.note());
        String doc = null;
        if (in.linkKind() != null && in.linkId() != null) {
            doc = balances.documentNo(in.customerId(), in.linkKind(), in.linkId());
            c.setLinkKind(in.linkKind());
            c.setLinkId(in.linkId());
        }
        cheques.save(c);
        ledger.credit(c.getCustomer(), LedgerEntry.Type.CHEQUE, c.getReceivedOn(), c.getAmount(), c.getSerialNo(), doc, c.getLinkKind(), c.getLinkId());
        String got = (c.getKind() == Cheque.Kind.CHEQUE ? "Çek alındı: " : "Senet alındı: ") + c.getSerialNo() + ", " + c.getAmount().toPlainString() + " ₺";
        activity.flow("CHEQUE", c.getId(), got + (doc == null ? "" : ", " + doc + " için"));
        activity.log("CUSTOMER", c.getCustomer().getId(), got);
        if (c.getLinkKind() != null && !c.getLinkKind().equals("TICKET")) activity.log(c.getLinkKind(), c.getLinkId(), got);
        return ChequeDto.of(c);
    }

    @PutMapping("/{id}/status")
    ChequeDto move(@PathVariable Long id, @Valid @RequestBody MoveInput in) {
        Cheque c = cheques.findById(id).orElseThrow(() -> ApiException.notFound("Çek/senet"));
        com.derli.common.BranchScope.guard(c.getBranchId());
        Cheque.Status from = c.getStatus();
        if (!from.next().contains(in.status())) throw ApiException.rule("Bu durum değişikliği yapılamaz");
        if (in.status() == Cheque.Status.ENDORSED) {
            if (in.endorsedTo() == null || in.endorsedTo().isBlank()) throw ApiException.rule("Kime ciro edildiğini yazın");
            c.setEndorsedTo(in.endorsedTo().trim());
        }
        c.setStatus(in.status());
        activity.flow("CHEQUE", c.getId(), switch (in.status()) {
            case PORTFOLIO -> "Portföye geri alındı";
            case DEPOSITED -> "Bankaya verildi";
            case ENDORSED -> "Ciro edildi: " + c.getEndorsedTo();
            case COLLECTED -> "Tahsil edildi";
            case BOUNCED -> "Karşılıksız çıktı, borç geri yazıldı";
            case RETURNED -> "Müşteriye iade edildi";
        });
        LocalDate today = LocalDate.now();
        // Tahsil edilen çek bankaya para olarak girer; tahsil geri alınırsa çıkar
        if (in.status() == Cheque.Status.COLLECTED || from == Cheque.Status.COLLECTED)
            money.post(in.accountId() != null ? in.accountId() : money.bank(), today, in.status() == Cheque.Status.COLLECTED ? c.getAmount() : c.getAmount().negate(), "CHEQUE",
                    c.getCustomer().getTitle() + ", " + c.getSerialNo(), null);
        if (from.settlesDebt() && !in.status().settlesDebt())
            ledger.debit(c.getCustomer(), LedgerEntry.Type.CHEQUE_RETURN, today, c.getAmount(), c.getSerialNo(),
                    in.status() == Cheque.Status.BOUNCED ? "Karşılıksız" : "İade", c.getLinkKind(), c.getLinkId());
        else if (!from.settlesDebt() && in.status().settlesDebt())
            ledger.credit(c.getCustomer(), LedgerEntry.Type.CHEQUE, today, c.getAmount(), c.getSerialNo(), "Sonradan tahsil", c.getLinkKind(), c.getLinkId());
        return ChequeDto.of(c);
    }
}
