package com.derli.collab;

/**
 * Yorum, dosya ve özel alanların bağlı olduğu kayıt. Her modül kendi kaydını tanıtır; ortak altyapı modülleri bilmez.
 * Yeni bir sektör modülü bu arayüzü uygulayarak yorum, dosya ve özel alana hazır sahip olur.
 */
public interface RecordAccess {
    String entity();

    /** Oturumdaki kullanıcı kaydı göremiyorsa hata atar. */
    void read(Long id);

    default void write(Long id) {
        read(id);
    }

    default boolean comments() {
        return false;
    }

    /** Bildirimde görünen ad ve bağlantı. */
    default String title(Long id) {
        return "Kayıt";
    }

    default String link(Long id) {
        return "/";
    }

    /** Özel alanın hangi türlerde görüneceğini belirler; türü olmayan kayıtta boş. */
    default Long typeId(Long id) {
        return null;
    }

    /** Anılan kullanıcı kaydı görebilir mi? */
    default boolean visibleTo(Long id, Long userId) {
        return true;
    }
}
