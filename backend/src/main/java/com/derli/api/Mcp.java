package com.derli.api;

import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * MCP sunucusu: yapay zekâ araçları (Claude, ChatGPT ve benzerleri) Derlip'e buradan bağlanır.
 * Aktarım "Streamable HTTP"dir ve durumsuzdur: her istek tek bir JSON-RPC iletisidir, cevap düz JSON döner (akış açılmaz).
 * Araçlar {@link Tools} listesidir; anahtarın rolü neyi görüyorsa yapay zekâ onu görür, yazan araçlar yalnızca "yazabilir" anahtarda çıkar.
 */
@RestController
public class Mcp {
    private static final List<String> VERSIONS = List.of("2025-06-18", "2025-03-26", "2024-11-05");

    private final Tools tools;

    Mcp(Tools tools) {
        this.tools = tools;
    }

    private static Map<String, Object> result(Object id, Object result) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("jsonrpc", "2.0");
        out.put("id", id);
        out.put("result", result);
        return out;
    }

    private static Map<String, Object> error(Object id, int code, String message) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("jsonrpc", "2.0");
        out.put("id", id);
        out.put("error", Map.of("code", code, "message", message));
        return out;
    }

    /** Sunucudan istemciye akış sunulmaz. */
    @GetMapping({"/api/mcp", "/api/mcp/k/{key}"})
    ResponseEntity<Void> stream() {
        return ResponseEntity.status(405).header("Allow", "POST").build();
    }

    @PostMapping({"/api/mcp", "/api/mcp/k/{key}"})
    @SuppressWarnings("unchecked")
    ResponseEntity<Object> handle(HttpServletRequest req, @RequestBody Object message) {
        boolean writes = Boolean.TRUE.equals(req.getAttribute(KeyAuth.WRITES)), hide = Boolean.TRUE.equals(req.getAttribute(KeyAuth.HIDE));
        if (message instanceof List<?> batch) {
            List<Map<String, Object>> out = batch.stream().map(m -> one((Map<String, Object>) m, writes, hide)).filter(java.util.Objects::nonNull).toList();
            return out.isEmpty() ? ResponseEntity.accepted().build() : ResponseEntity.ok(out);
        }
        if (!(message instanceof Map<?, ?>)) return ResponseEntity.badRequest().body(error(null, -32600, "Geçersiz istek"));
        Object out = one((Map<String, Object>) message, writes, hide);
        return out == null ? ResponseEntity.accepted().build() : ResponseEntity.ok(out);
    }

    /** Tek ileti. Bildirim (id'siz ileti) cevapsızdır: null döner. */
    @SuppressWarnings("unchecked")
    private Map<String, Object> one(Map<String, Object> m, boolean writes, boolean hide) {
        Object id = m.get("id");
        String method = String.valueOf(m.get("method"));
        Map<String, Object> params = m.get("params") instanceof Map<?, ?> p ? (Map<String, Object>) p : Map.of();
        if (!m.containsKey("id")) return null;
        switch (method) {
            case "initialize" -> {
                String wanted = String.valueOf(params.get("protocolVersion"));
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("protocolVersion", VERSIONS.contains(wanted) ? wanted : VERSIONS.get(0));
                out.put("capabilities", Map.of("tools", Map.of("listChanged", false)));
                out.put("serverInfo", Map.of("name", "derlip", "title", "Derlip", "version", "1.0.0"));
                out.put("instructions", "Derlip bir işletme programıdır (müşteri, stok, satış, fatura, teknik servis). Araçlar bu firmanın kayıtlarını okur"
                        + (writes ? " ve taslak açar (müşteri, teklif, servis kaydı, not); fatura kesmez, tahsilat girmez, stok oynatmaz." : "; hiçbir kaydı değiştirmez.")
                        + " Tutarlar Türk lirasıdır. Sayı sorularında önce rapor_kaynaklari, sonra rapor_calistir kullanın. Yetki olmayan veri için araç hata döner; tahmin yürütmeyin.");
                return result(id, out);
            }
            case "ping" -> {
                return result(id, Map.of());
            }
            case "tools/list" -> {
                return result(id, Map.of("tools", tools.visible(writes).stream().map(t -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("name", t.name());
                    row.put("title", t.title());
                    row.put("description", t.desc());
                    row.put("inputSchema", t.schema());
                    row.put("annotations", Map.of("readOnlyHint", !t.write(), "destructiveHint", false, "openWorldHint", false));
                    return row;
                }).toList()));
            }
            case "tools/call" -> {
                String name = String.valueOf(params.get("name"));
                Map<String, Object> args = params.get("arguments") instanceof Map<?, ?> a ? (Map<String, Object>) a : Map.of();
                try {
                    return result(id, Map.of("content", List.of(Map.of("type", "text", "text", tools.call(name, args, writes, hide))), "isError", false));
                } catch (Tools.Failed e) {
                    return result(id, Map.of("content", List.of(Map.of("type", "text", "text", e.getMessage())), "isError", true));
                }
            }
            default -> {
                return error(id, -32601, "Bilinmeyen yöntem: " + method);
            }
        }
    }
}
