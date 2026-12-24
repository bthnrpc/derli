package com.derli.collab;

import com.derli.common.ApiException;
import com.derli.security.AppUser;
import com.derli.security.CurrentUser;
import com.derli.work.Notifier;
import com.derli.work.ProjectService;
import com.derli.work.TaskService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/** Yorum ve dosya: iş, servis kaydı ve alış faturası ortak kullanır. Erişim, bağlı olduğu kaydın kuralına uyar. */
@RestController
@RequestMapping("/api")
@Transactional
public class CollabController {
    private static final Pattern MENTION = Pattern.compile("@([\\p{L}0-9._-]+)");
    /** Tarayıcıda güvenle gösterilebilen türler; gerisi (SVG ve HTML dahil) yalnızca indirilir. */
    private static final Set<String> INLINE = Set.of("image/jpeg", "image/png", "image/webp", "image/gif", "application/pdf");

    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final TaskService tasks;
    private final Map<String, RecordAccess> records;
    private final ProjectService projects;
    private final Notifier notifier;
    private final Path dir;

    CollabController(JdbcClient jdbc, CurrentUser currentUser, TaskService tasks, List<RecordAccess> records, ProjectService projects, Notifier notifier,
                     @Value("${derli.files-dir}") String dir) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.tasks = tasks;
        this.records = records.stream().collect(java.util.stream.Collectors.toMap(RecordAccess::entity, r -> r));
        this.projects = projects;
        this.notifier = notifier;
        this.dir = Path.of(dir).toAbsolutePath().normalize();
    }

    public record CommentInput(@NotBlank @Size(max = 10000) String body) {}
    public record CommentDto(Long id, Long userId, String userName, String body, Instant createdAt) {}
    public record FileDto(Long id, Long userId, String userName, String name, String contentType, long size, Instant createdAt) {}
    record Stored(Long id, String entity, Long entityId, Long userId, String name, String contentType, String storageKey) {}

    private RecordAccess access(String entity, Long id) {
        RecordAccess r = records.get(entity);
        if (r == null) throw ApiException.notFound("Kayıt");
        r.read(id);
        return r;
    }

    @GetMapping("/comments/{entity}/{id}")
    List<CommentDto> comments(@PathVariable String entity, @PathVariable Long id) {
        access(entity, id);
        return jdbc.sql("select c.id, c.user_id, u.full_name, c.body, c.created_at from comment c join app_user u on u.id = c.user_id where c.entity = :e and c.entity_id = :i order by c.id")
                .param("e", entity).param("i", id).query((rs, n) -> new CommentDto(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getTimestamp(5).toInstant())).list();
    }

    /** "@kullanıcıadı" yazılan kişiye bildirim gider; işte ayrıca takip edenlere de. */
    @PostMapping("/comments/{entity}/{id}")
    void comment(@PathVariable String entity, @PathVariable Long id, @Valid @RequestBody CommentInput in) {
        RecordAccess record = access(entity, id);
        if (!record.comments()) throw ApiException.notFound("Kayıt");
        AppUser me = currentUser.get();
        jdbc.sql("insert into comment (entity, entity_id, user_id, body) values (:e, :i, :u, :b)").param("e", entity).param("i", id).param("u", me.getId()).param("b", in.body().trim()).update();
        Set<Long> mentioned = new LinkedHashSet<>();
        MENTION.matcher(in.body()).results().map(m -> m.group(1).replaceAll("[._-]+$", "")).distinct().limit(20).forEach(name ->
                jdbc.sql("select id from app_user where lower(username) = lower(:n) and active").param("n", name).query(Long.class).optional().ifPresent(mentioned::add));
        String where = record.link(id), title = record.title(id);
        // Kaydı göremeyen birine içerik sızmasın
        mentioned.removeIf(u -> !record.visibleTo(id, u) && !isManager(u));
        if (entity.equals("TASK")) {
            mentioned.forEach(u -> tasks.watch(id, u, true));
            tasks.watch(id, me.getId(), true);
            Set<Long> rest = tasks.watchers(id);
            rest.removeAll(mentioned);
            notifier.send(rest, "%s yorum yazdı: %s".formatted(me.getFullName(), title), where);
        }
        notifier.send(mentioned, "%s sizden bahsetti: %s".formatted(me.getFullName(), title), where);
    }

    private boolean isManager(Long user) {
        return jdbc.sql("select count(*) from app_user a where a.id = :u and " + com.derli.security.Access.sqlOffice("a")).param("u", user).query(Long.class).single() > 0;
    }

    @DeleteMapping("/comments/{id}")
    void deleteComment(@PathVariable Long id) {
        record C(String entity, Long entityId, Long userId) {}
        C c = jdbc.sql("select entity, entity_id, user_id from comment where id = :i").param("i", id).query(C.class).optional().orElseThrow(() -> ApiException.notFound("Yorum"));
        access(c.entity(), c.entityId());
        if (!c.userId().equals(currentUser.get().getId())) projects.requireManager();
        jdbc.sql("delete from comment where id = :i").param("i", id).update();
    }

    @GetMapping("/files/{entity}/{id}")
    List<FileDto> files(@PathVariable String entity, @PathVariable Long id) {
        access(entity, id);
        return jdbc.sql("select f.id, f.user_id, u.full_name, f.name, f.content_type, f.size, f.created_at from attachment f join app_user u on u.id = f.user_id where f.entity = :e and f.entity_id = :i order by f.id")
                .param("e", entity).param("i", id).query((rs, n) -> new FileDto(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getLong(6), rs.getTimestamp(7).toInstant())).list();
    }

    @PostMapping("/files/{entity}/{id}")
    void upload(@PathVariable String entity, @PathVariable Long id, @RequestParam("file") MultipartFile file) throws IOException {
        access(entity, id);
        if (file.isEmpty()) throw ApiException.rule("Dosya boş");
        // Diskte rastgele ad kullanılır; kullanıcının verdiği ad yalnızca veritabanında durur
        String key = UUID.randomUUID().toString();
        // Her firmanın dosyaları kendi klasöründedir
        Files.createDirectories(com.derli.tenant.Tenants.files(dir));
        Path target = com.derli.tenant.Tenants.files(dir).resolve(key);
        onRollbackDelete(target);
        try (InputStream in = file.getInputStream()) {
            Files.copy(in, target);
        }
        String name = Objects.requireNonNullElse(file.getOriginalFilename(), "dosya").replaceAll(".*[/\\\\]", "").replaceAll("\\p{Cntrl}", "");
        String type = Objects.requireNonNullElse(file.getContentType(), "application/octet-stream");
        jdbc.sql("insert into attachment (entity, entity_id, user_id, name, content_type, size, storage_key) values (:e, :i, :u, :n, :t, :s, :k)").param("e", entity).param("i", id)
                .param("u", currentUser.get().getId()).param("n", name.isBlank() ? "dosya" : name.length() > 255 ? name.substring(name.length() - 255) : name)
                .param("t", type.length() > 120 ? "application/octet-stream" : type).param("s", file.getSize()).param("k", key).update();
        if (entity.equals("TASK")) tasks.log(id, "Dosya eklendi: " + name);
    }

    @GetMapping("/files/{id}")
    ResponseEntity<Resource> download(@PathVariable Long id) {
        Stored f = stored(id);
        access(f.entity(), f.entityId());
        Path path = com.derli.tenant.Tenants.files(dir).resolve(f.storageKey());
        if (!Files.exists(path)) throw ApiException.notFound("Dosya diskte");
        boolean inline = INLINE.contains(f.contentType());
        return ResponseEntity.ok().contentType(inline ? MediaType.parseMediaType(f.contentType()) : MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, (inline ? ContentDisposition.inline() : ContentDisposition.attachment()).filename(f.name(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff").header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; sandbox")
                .cacheControl(CacheControl.noCache().cachePrivate()).body(new FileSystemResource(path));
    }

    @DeleteMapping("/files/{id}")
    void deleteFile(@PathVariable Long id) {
        Stored f = stored(id);
        access(f.entity(), f.entityId());
        if (!f.userId().equals(currentUser.get().getId())) projects.requireManager();
        jdbc.sql("delete from attachment where id = :i").param("i", id).update();
        if (f.entity().equals("TASK")) tasks.log(f.entityId(), "Dosya silindi: " + f.name());
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    Files.deleteIfExists(com.derli.tenant.Tenants.files(dir).resolve(f.storageKey()));
                } catch (IOException ignored) {
                    // Kayıt silindi; diskte kalan dosyaya erişim yok
                }
            }
        });
    }

    private static void onRollbackDelete(Path target) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_COMMITTED) return;
                try {
                    Files.deleteIfExists(target);
                } catch (IOException ignored) {
                    // Sahipsiz dosya kalır, erişilemez
                }
            }
        });
    }

    private Stored stored(Long id) {
        return jdbc.sql("select id, entity, entity_id, user_id, name, content_type, storage_key from attachment where id = :i").param("i", id).query(Stored.class).optional()
                .orElseThrow(() -> ApiException.notFound("Dosya"));
    }
}
