package com.derli.common;

import java.util.List;
import java.util.Set;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * İsteğin şube kapsamı; org.BranchInterceptor doldurur. Tek şubeli kurulumda ve bütün şubeler seçiliyken kapsam yoktur.
 * İstek dışında (zamanlanmış iş, test) da kapsam yoktur; yeni kayıt o zaman veritabanında ilk şubeye yazılır.
 */
public final class BranchScope {
    public static final String VISIBLE = "derli.branches", ACTIVE = "derli.branch", ALLOWED = "derli.branches.allowed";

    private BranchScope() {}

    /** Seçili şubeler; null ise hepsi. */
    @SuppressWarnings("unchecked")
    public static Set<Long> visible() {
        RequestAttributes a = RequestContextHolder.getRequestAttributes();
        return a == null ? null : (Set<Long>) a.getAttribute(VISIBLE, RequestAttributes.SCOPE_REQUEST);
    }

    /** Yeni kaydın yazılacağı şube: seçililerin ilki. */
    public static Long active() {
        RequestAttributes a = RequestContextHolder.getRequestAttributes();
        return a == null ? null : (Long) a.getAttribute(ACTIVE, RequestAttributes.SCOPE_REQUEST);
    }

    public static boolean sees(Long branchId) {
        Set<Long> v = visible();
        return v == null || branchId == null || v.contains(branchId);
    }

    /** Şubesi kısıtlı kullanıcı başka şubenin kaydını kimliğiyle de açamaz; kayıt yokmuş gibi davranılır. */
    @SuppressWarnings("unchecked")
    public static void guard(Long branchId) {
        RequestAttributes a = RequestContextHolder.getRequestAttributes();
        Set<Long> allowed = a == null ? null : (Set<Long>) a.getAttribute(ALLOWED, RequestAttributes.SCOPE_REQUEST);
        if (allowed != null && branchId != null && !allowed.contains(branchId)) throw ApiException.notFound("Kayıt");
    }

    /** Elle yazılan SQL'e eklenecek koşul; kapsam yoksa boş döner. Değerler sayı olduğu için metne gömülebilir. */
    public static String and(String column) {
        Set<Long> v = visible();
        return v == null ? "" : " and " + column + " in (" + ids().stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(",")) + ")";
    }

    /** SQL için: "(:allBranches or x.branch_id in (:branches))" koşulunun iki değeri. */
    public static boolean all() {
        return visible() == null;
    }

    public static List<Long> ids() {
        Set<Long> v = visible();
        return v == null || v.isEmpty() ? List.of(-1L) : List.copyOf(v);
    }
}
