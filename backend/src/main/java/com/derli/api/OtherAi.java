package com.derli.api;

import com.derli.common.ApiException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * "Soruyla sor" kutusunun Claude dışındaki sağlayıcılarla konuşması: OpenAI'nin sohbet biçimini (chat/completions, araç çağrısı) konuşan her adres.
 * OpenAI'nin kendisi, aynı biçimi konuşan başka sağlayıcılar ve firmanın kendi sunucusundaki yerel model bu yoldan bağlanır.
 * Araçlar ve kurallar Claude yolundakiyle aynıdır: yalnızca okuyan araçlar, soranın yetkisi, kişisel alanlar gönderilmez.
 */
@Component
public class OtherAi {
    private static final int MAX_ROUNDS = 8;

    public record Outcome(String answer, boolean ok, Set<String> steps, long inTokens, long outTokens) {}

    private final ObjectMapper json;
    private final Tools tools;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build();

    OtherAi(ObjectMapper json, Tools tools) {
        this.json = json;
        this.tools = tools;
    }

    /** Adresin sonuna yolu ekler; kullanıcı tam yolu yazdıysa ikinci kez eklenmez. */
    static String endpoint(String base) {
        String b = base.trim().replaceAll("/+$", "");
        return b.endsWith("/chat/completions") ? b : b + "/chat/completions";
    }

    @SuppressWarnings("unchecked")
    public Outcome ask(URI base, String key, String model, String system, List<Assistant.Turn> history, String question, List<Tools.Tool> usable, Mask mask) {
        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", system));
        if (history != null) for (Assistant.Turn t : history) {
            if (t.q() == null || t.q().isBlank() || t.a() == null || t.a().isBlank()) continue;
            messages.add(Map.of("role", "user", "content", mask.hide(Mask.plain(t.q()))));
            messages.add(Map.of("role", "assistant", "content", mask.hide(t.a())));
        }
        messages.add(Map.of("role", "user", "content", question));
        List<Map<String, Object>> defs = usable.stream().map(t -> Map.<String, Object>of("type", "function", "function", Map.of("name", t.name(), "description", t.desc(), "parameters", t.schema()))).toList();

        Set<String> steps = new LinkedHashSet<>();
        long in = 0, out = 0;
        for (int round = 0; round < MAX_ROUNDS; round++) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", model);
            body.put("messages", messages);
            if (!defs.isEmpty()) body.put("tools", defs);
            Map<String, Object> reply = send(base, key, json.writeValueAsString(body));
            if (reply.get("usage") instanceof Map<?, ?> u) {
                in += u.get("prompt_tokens") instanceof Number n ? n.longValue() : 0;
                out += u.get("completion_tokens") instanceof Number n ? n.longValue() : 0;
            }
            Map<String, Object> message = reply.get("choices") instanceof List<?> c && !c.isEmpty() && c.get(0) instanceof Map<?, ?> first && first.get("message") instanceof Map<?, ?> m ? (Map<String, Object>) m : null;
            if (message == null) return new Outcome("Yapay zekâ hizmetinden anlaşılır bir cevap gelmedi.", false, steps, in, out);
            List<Map<String, Object>> calls = message.get("tool_calls") instanceof List<?> l ? (List<Map<String, Object>>) l : List.of();
            if (calls.isEmpty()) {
                String answer = message.get("content") == null ? "" : String.valueOf(message.get("content")).trim();
                return answer.isEmpty() ? new Outcome("Cevap üretilemedi; soruyu başka sözlerle yeniden sorun.", false, steps, in, out) : new Outcome(mask.show(answer), true, steps, in, out);
            }
            // Araç çağıran ileti olduğu gibi geri gönderilir, ardından her çağrının sonucu
            Map<String, Object> echo = new LinkedHashMap<>();
            echo.put("role", "assistant");
            echo.put("content", message.get("content"));
            echo.put("tool_calls", calls);
            messages.add(echo);
            for (Map<String, Object> call : calls) {
                Map<String, Object> fn = call.get("function") instanceof Map<?, ?> f ? (Map<String, Object>) f : Map.of();
                String name = String.valueOf(fn.get("name")), result;
                usable.stream().filter(t -> t.name().equals(name)).findFirst().ifPresent(t -> steps.add(t.title()));
                try {
                    if (usable.stream().noneMatch(t -> t.name().equals(name))) throw new Tools.Failed("Bu araç kullanılamıyor");
                    Object args = fn.get("arguments") == null || String.valueOf(fn.get("arguments")).isBlank() ? Map.of() : json.readValue(String.valueOf(fn.get("arguments")), Object.class);
                    result = mask.alias(tools.call(name, mask.show(args instanceof Map<?, ?> a ? (Map<String, Object>) a : Map.<String, Object>of()), false, true));
                } catch (Tools.Failed e) {
                    result = "Hata: " + e.getMessage();
                } catch (RuntimeException e) {
                    result = "Hata: araç çalıştırılamadı";
                }
                Map<String, Object> toolMessage = new LinkedHashMap<>();
                toolMessage.put("role", "tool");
                toolMessage.put("tool_call_id", call.get("id"));
                toolMessage.put("content", result);
                messages.add(toolMessage);
            }
        }
        return new Outcome("Bu soru çok adım gerektirdi ve tamamlanamadı; soruyu daraltıp yeniden sorun.", false, steps, in, out);
    }

    /** Tek istek, kayıt gönderilmez: model verilen aracı doldurursa değerleri ("args"), doldurmazsa yazdığı söz ("text") döner. */
    @SuppressWarnings("unchecked")
    public Map<String, Object> route(URI base, String key, String model, String system, String question, String toolName, String toolDesc, Map<String, Object> schema) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("messages", List.of(Map.of("role", "system", "content", system), Map.of("role", "user", "content", question)));
        body.put("tools", List.of(Map.of("type", "function", "function", Map.of("name", toolName, "description", toolDesc, "parameters", schema))));
        Map<String, Object> reply = send(base, key, json.writeValueAsString(body));
        Map<String, Object> out = new LinkedHashMap<>();
        if (reply.get("usage") instanceof Map<?, ?> u) {
            out.put("in", u.get("prompt_tokens") instanceof Number n ? n.longValue() : 0L);
            out.put("out", u.get("completion_tokens") instanceof Number n ? n.longValue() : 0L);
        }
        Map<String, Object> message = reply.get("choices") instanceof List<?> c && !c.isEmpty() && c.get(0) instanceof Map<?, ?> first && first.get("message") instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
        if (message.get("tool_calls") instanceof List<?> calls && !calls.isEmpty() && calls.get(0) instanceof Map<?, ?> call && call.get("function") instanceof Map<?, ?> fn) {
            try {
                Object args = fn.get("arguments") == null || String.valueOf(fn.get("arguments")).isBlank() ? Map.of() : json.readValue(String.valueOf(fn.get("arguments")), Object.class);
                out.put("args", args instanceof Map<?, ?> ? args : Map.of());
            } catch (RuntimeException e) {
                out.put("args", Map.of());
            }
        } else out.put("text", message.get("content") == null ? "" : String.valueOf(message.get("content")).trim());
        return out;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> send(URI base, String key, String body) {
        try {
            HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(endpoint(base.toString()))).timeout(Duration.ofSeconds(120)).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
            if (key != null && !key.isBlank()) req.header("Authorization", "Bearer " + key);
            HttpResponse<String> res = http.send(req.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (res.statusCode() == 401 || res.statusCode() == 403) throw ApiException.rule("Yapay zekâ anahtarı geçersiz (Ayarlar, API ve yapay zekâ)");
            if (res.statusCode() == 404) throw ApiException.rule("Yapay zekâ adresi ya da model adı bulunamadı (Ayarlar, API ve yapay zekâ)");
            if (res.statusCode() == 429) throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Yapay zekâ hizmeti şu an yoğun; biraz sonra yeniden deneyin");
            if (res.statusCode() >= 300) throw new ApiException(HttpStatus.BAD_GATEWAY, "Yapay zekâ hizmeti cevap vermedi; biraz sonra yeniden deneyin");
            return json.readValue(res.body(), Object.class) instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Yapay zekâ hizmetine ulaşılamadı");
        } catch (java.io.IOException | tools.jackson.core.JacksonException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Yapay zekâ hizmetine ulaşılamadı");
        }
    }
}
