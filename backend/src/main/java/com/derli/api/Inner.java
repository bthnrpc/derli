package com.derli.api;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.HandlerExecutionChain;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.ServletRequestPathUtils;

/**
 * Programın kendi ucunu aynı isteğin içinden çağırır. Dışarıya açık API, MCP araçları ve "soruyla sor" kutusu veriyi buradan alır:
 * çağrı, o ucun bütün denetimlerinden (uygulama açık mı, yetki, özel izin, şube) geçer; yetki kuralı ikinci bir yere yazılmaz.
 * Çağıran, oturumdaki kullanıcıdır (anahtarla gelen istekte anahtarın bağlantı kullanıcısı).
 */
@Component
public class Inner {
    public record Result(int status, String contentType, byte[] body) {
        public boolean ok() {
            return status >= 200 && status < 300;
        }

        public String text() {
            return new String(body, StandardCharsets.UTF_8);
        }
    }

    private final org.springframework.context.ApplicationContext context;
    private volatile RequestMappingHandlerMapping mapping;
    private volatile RequestMappingHandlerAdapter adapter;
    private volatile HandlerExceptionResolver errors;

    Inner(org.springframework.context.ApplicationContext context) {
        this.context = context;
    }

    /** Web katmanının parçaları ilk çağrıda alınır: bu sınıf onlardan önce kurulur (denetleyiciler buna bağlıdır). */
    private void wire() {
        if (mapping != null) return;
        adapter = context.getBean(RequestMappingHandlerAdapter.class);
        errors = context.getBean("handlerExceptionResolver", HandlerExceptionResolver.class);
        mapping = context.getBean("requestMappingHandlerMapping", RequestMappingHandlerMapping.class);
    }

    public Result get(String path, Map<String, String> query) {
        return call("GET", path, query, null);
    }

    /**
     * Yalnız yöneticinin çağırabildiği uçlar. Asıl kural güvenlik süzgecindedir (SecurityConfig) ama iç çağrı süzgeçten geçmez;
     * bu yüzden yönetici olmayan adına buralara iç çağrı hiç yapılmaz. Güvenlik süzgecine yönetici kuralı eklenince buraya da yazılır.
     */
    private static final List<String> ADMIN_ONLY = List.of("/api/users", "/api/roles", "/api/org", "/api/settings", "/api/definitions", "/api/sales/history", "/api/modules", "/api/features",
            "/api/firms", "/api/automation", "/api/keys", "/api/assistant", "/api/oauth", "/api/einvoice/config", "/api/channels/connections", "/api/google", "/api/requests/rules", "/api/v1", "/api/mcp", "/api/public", "/api/auth", "/api/signup", "/api/audit", "/api/export");

    public Result call(String method, String path, Map<String, String> query, String body) {
        boolean admin = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication() != null
                && org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        boolean clean = path.startsWith("/api/") && path.matches("[A-Za-z0-9/_-]+") && !path.contains("//");
        if (!clean || (!admin && ADMIN_ONLY.stream().anyMatch(p -> path.equals(p) || path.startsWith(p + "/"))))
            return new Result(403, "application/json", "{\"message\":\"Bu işlem için yetkiniz yok\"}".getBytes(StandardCharsets.UTF_8));
        wire();
        ServletRequestAttributes outer = (ServletRequestAttributes) RequestContextHolder.currentRequestAttributes();
        Req req = new Req(outer.getRequest(), method, path, query == null ? Map.of() : query, body);
        Res res = new Res(outer.getResponse());
        RequestAttributes before = RequestContextHolder.getRequestAttributes();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req, res));
        Object handler = null;
        List<HandlerInterceptor> ran = new ArrayList<>();
        try {
            ServletRequestPathUtils.parseAndCache(req);
            HandlerExecutionChain chain = mapping.getHandler(req);
            if (chain == null) return new Result(404, "application/json", "{\"message\":\"Böyle bir adres yok\"}".getBytes(StandardCharsets.UTF_8));
            handler = chain.getHandler();
            for (HandlerInterceptor i : chain.getInterceptorList()) {
                ran.add(i);
                if (!i.preHandle(req, res, handler)) return res.result();
            }
            adapter.handle(req, res, handler);
        } catch (Exception e) {
            res.reset();
            if (errors.resolveException(req, res, handler, e) == null) {
                org.slf4j.LoggerFactory.getLogger(Inner.class).warn("İç çağrı hatası: {} {}", method, path, e);
                res.setStatus(500);
                res.write("{\"message\":\"İşlem yapılamadı\"}");
            }
        } finally {
            for (int i = ran.size() - 1; i >= 0; i--) {
                try { ran.get(i).afterCompletion(req, res, handler, null); } catch (Exception ignored) { }
            }
            RequestContextHolder.setRequestAttributes(before);
        }
        return res.result();
    }

    /** Asıl isteğin üstüne başka yöntem, adres ve gövde giydirir; öznitelikleri kendine aittir (iç çağrı dış isteğin eşleşme bilgisini bozmasın). */
    private static final class Req extends HttpServletRequestWrapper {
        private final String method, path;
        private final Map<String, String> query;
        private final byte[] body;
        private final Map<String, Object> attrs = new HashMap<>();

        Req(HttpServletRequest real, String method, String path, Map<String, String> query, String body) {
            super(real);
            this.method = method;
            this.path = path;
            this.query = new LinkedHashMap<>(query);
            this.body = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
        }

        @Override public String getMethod() { return method; }
        @Override public String getRequestURI() { return getContextPath() + path; }
        @Override public StringBuffer getRequestURL() { return new StringBuffer(getScheme() + "://" + getServerName() + path); }
        @Override public String getServletPath() { return path; }
        @Override public String getPathInfo() { return null; }
        @Override public String getQueryString() { return null; }
        @Override public String getParameter(String name) { return query.get(name); }
        @Override public Map<String, String[]> getParameterMap() {
            Map<String, String[]> out = new LinkedHashMap<>();
            query.forEach((k, v) -> out.put(k, new String[] {v}));
            return out;
        }
        @Override public Enumeration<String> getParameterNames() { return Collections.enumeration(query.keySet()); }
        @Override public String[] getParameterValues(String name) { return query.containsKey(name) ? new String[] {query.get(name)} : null; }
        @Override public String getContentType() { return body.length == 0 ? null : "application/json"; }
        @Override public int getContentLength() { return body.length; }
        @Override public long getContentLengthLong() { return body.length; }
        @Override public String getCharacterEncoding() { return "UTF-8"; }
        @Override public String getHeader(String name) {
            if (name.equalsIgnoreCase("Content-Type")) return getContentType();
            if (name.equalsIgnoreCase("Content-Length")) return String.valueOf(body.length);
            if (name.equalsIgnoreCase("Accept")) return "application/json";
            return super.getHeader(name);
        }
        @Override public Enumeration<String> getHeaders(String name) {
            String one = getHeader(name);
            return name.equalsIgnoreCase("Content-Type") || name.equalsIgnoreCase("Content-Length") || name.equalsIgnoreCase("Accept")
                    ? Collections.enumeration(one == null ? List.<String>of() : List.of(one)) : super.getHeaders(name);
        }
        @Override public Enumeration<String> getHeaderNames() {
            List<String> names = new ArrayList<>(Collections.list(super.getHeaderNames()));
            names.removeIf(n -> n.equalsIgnoreCase("Content-Type") || n.equalsIgnoreCase("Content-Length") || n.equalsIgnoreCase("Accept"));
            names.add("Accept");
            if (body.length > 0) { names.add("Content-Type"); names.add("Content-Length"); }
            return Collections.enumeration(names);
        }
        @Override public ServletInputStream getInputStream() {
            ByteArrayInputStream in = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override public boolean isFinished() { return in.available() == 0; }
                @Override public boolean isReady() { return true; }
                @Override public void setReadListener(ReadListener l) { }
                @Override public int read() { return in.read(); }
            };
        }
        @Override public BufferedReader getReader() { return new BufferedReader(new InputStreamReader(new ByteArrayInputStream(body), StandardCharsets.UTF_8)); }
        @Override public Object getAttribute(String name) { return attrs.get(name); }
        @Override public void setAttribute(String name, Object value) { if (value == null) attrs.remove(name); else attrs.put(name, value); }
        @Override public void removeAttribute(String name) { attrs.remove(name); }
        @Override public Enumeration<String> getAttributeNames() { return Collections.enumeration(new ArrayList<>(attrs.keySet())); }
    }

    /** Cevabı bellekte toplar; asıl cevaba hiçbir şey yazmaz. */
    private static final class Res extends HttpServletResponseWrapper {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private final Map<String, String> headers = new LinkedHashMap<>();
        private PrintWriter writer;
        private int status = 200;
        private String type;

        Res(HttpServletResponse real) {
            super(real);
        }

        Result result() {
            if (writer != null) writer.flush();
            return new Result(status, type, out.toByteArray());
        }

        void write(String text) {
            out.writeBytes(text.getBytes(StandardCharsets.UTF_8));
            type = "application/json";
        }

        @Override public ServletOutputStream getOutputStream() {
            return new ServletOutputStream() {
                @Override public boolean isReady() { return true; }
                @Override public void setWriteListener(WriteListener l) { }
                @Override public void write(int b) { out.write(b); }
            };
        }
        @Override public PrintWriter getWriter() {
            if (writer == null) writer = new PrintWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8));
            return writer;
        }
        @Override public void setStatus(int sc) { status = sc; }
        @Override public int getStatus() { return status; }
        @Override public void sendError(int sc) { status = sc; }
        @Override public void sendError(int sc, String msg) { status = sc; }
        @Override public void sendRedirect(String location) { status = 302; }
        @Override public void setContentType(String t) { type = t; }
        @Override public String getContentType() { return type; }
        @Override public void setCharacterEncoding(String c) { }
        @Override public String getCharacterEncoding() { return "UTF-8"; }
        @Override public void setContentLength(int len) { }
        @Override public void setContentLengthLong(long len) { }
        @Override public void setHeader(String name, String value) { if (name.equalsIgnoreCase("Content-Type")) type = value; else headers.put(name, value); }
        @Override public void addHeader(String name, String value) { setHeader(name, value); }
        @Override public void setIntHeader(String name, int value) { headers.put(name, String.valueOf(value)); }
        @Override public void addIntHeader(String name, int value) { headers.put(name, String.valueOf(value)); }
        @Override public void setDateHeader(String name, long date) { }
        @Override public void addDateHeader(String name, long date) { }
        @Override public boolean containsHeader(String name) { return headers.containsKey(name); }
        @Override public String getHeader(String name) { return name.equalsIgnoreCase("Content-Type") ? type : headers.get(name); }
        @Override public java.util.Collection<String> getHeaders(String name) { String v = getHeader(name); return v == null ? List.of() : List.of(v); }
        @Override public java.util.Collection<String> getHeaderNames() { return headers.keySet(); }
        @Override public void addCookie(jakarta.servlet.http.Cookie c) { }
        @Override public boolean isCommitted() { return false; }
        @Override public void flushBuffer() { }
        @Override public void setBufferSize(int size) { }
        @Override public void resetBuffer() { if (writer != null) writer.flush(); out.reset(); }
        @Override public void reset() { resetBuffer(); status = 200; type = null; headers.clear(); }
        @Override public void setLocale(java.util.Locale loc) { }
    }
}
