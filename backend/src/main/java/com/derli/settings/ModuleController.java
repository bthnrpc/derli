package com.derli.settings;

import com.derli.common.ApiException;
import com.derli.tenant.Tenants;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/**
 * Mağaza: firmanın yöneticisi izinli modülleri açıp kapatır ya da sektör paketi seçer.
 * Ortak bulutta ana adresin yöneticisi firmaların anlaşmasındaki ücretli modülleri belirler.
 */
@RestController
@RequestMapping("/api/modules")
@RequiredArgsConstructor
public class ModuleController {
    private final Modules modules;
    private final Tenants tenants;

    /** allowed: açılabilir. paid: ücretli. open: şu an açık. neededBy: açık oldukları için bunu kapattırmayan modüller. */
    public record Row(String key, String name, String desc, List<String> needs, boolean paid, boolean allowed, boolean open, List<String> neededBy) {}
    /** host: ortak bulutun ana adresi (firmaların anlaşması buradan yönetilir). */
    public record View(List<Row> modules, List<Modules.Pack> packs, boolean host) {}
    public record Toggle(@NotNull Boolean open) {}
    public record License(@NotNull @Size(max = 20) List<String> modules) {}

    @GetMapping
    View view() {
        Set<String> allowed = modules.allowed(), open = modules.open();
        List<Row> rows = Modules.CATALOG.stream().map(d -> new Row(d.key(), d.name(), d.desc(), d.needs(), modules.isPaid(d.key()), allowed.contains(d.key()), open.contains(d.key()),
                Modules.CATALOG.stream().filter(x -> open.contains(x.key()) && !x.key().equals(d.key()) && Modules.withNeeds(List.of(x.key())).contains(d.key())).map(Modules.Def::name).toList())).toList();
        return new View(rows, Modules.PACKS, tenants.enabled() && Tenants.current() == null);
    }

    @PutMapping("/{key}")
    View set(@PathVariable String key, @Valid @RequestBody Toggle in) {
        modules.set(key, in.open());
        return view();
    }

    @PostMapping("/packs/{key}")
    View pack(@PathVariable String key) {
        modules.apply(key);
        return view();
    }

    /** Ortak buluttaki firmalar ve anlaşmalarındaki ücretli modüller; yalnızca ana adreste. */
    @GetMapping("/firms")
    List<Tenants.Firm> firms() {
        host();
        return tenants.firms();
    }

    @PutMapping("/firms/{slug}")
    List<Tenants.Firm> license(@PathVariable String slug, @Valid @RequestBody License in) {
        host();
        if (!Modules.keys().containsAll(in.modules())) throw ApiException.rule("Bilinmeyen uygulama");
        tenants.license(slug, in.modules().stream().filter(modules::isPaid).toList());
        return tenants.firms();
    }

    private void host() {
        if (!tenants.enabled() || Tenants.current() != null) throw ApiException.notFound("Sayfa");
    }
}
