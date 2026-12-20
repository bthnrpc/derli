package com.derli.common;

import java.io.IOException;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.PathResourceResolver;

/** Arayüz adresleri (/servis/5 gibi) doğrudan açıldığında veya yenilendiğinde index.html döner. */
@Configuration
public class SpaConfig implements WebMvcConfigurer {
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        // Derlemenin ürettiği dosyaların adında içerik özeti vardır (index-AbC123.js): içerik değişince ad değişir, bu yüzden tarayıcı bir yıl saklayabilir.
        // Önbellek yokken 760 KB'lık program her sayfa yenilemesinde baştan iniyordu.
        registry.addResourceHandler("/assets/**").addResourceLocations("classpath:/static/assets/")
                .setCacheControl(org.springframework.http.CacheControl.maxAge(java.time.Duration.ofDays(365)).cachePublic().immutable());
        registry.addResourceHandler("/**").addResourceLocations("classpath:/static/").resourceChain(true)
                .addResolver(new PathResourceResolver() {
                    @Override
                    protected Resource getResource(String path, Resource location) throws IOException {
                        Resource found = super.getResource(path, location);
                        if (found != null || path.startsWith("api/") || path.contains(".")) return found;
                        return super.getResource("index.html", location);
                    }
                });
    }
}
