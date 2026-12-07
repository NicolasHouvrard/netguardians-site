package com.logicielpourtous.site.config;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import com.logicielpourtous.site.features.commun.TenantInterceptor;
import com.logicielpourtous.site.config.ModuleSecurityInterceptor;

import java.nio.file.Paths;
import java.io.File;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    @Value("${app.upload-dir:uploads}")
    private String uploadDir;

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        // ── Uploads (fichiers hors JAR) ───────────────────────────────────────
        String absolutePath = new File(uploadDir).getAbsolutePath();
        if (!absolutePath.endsWith(File.separator)) absolutePath += File.separator;
        registry.addResourceHandler("/uploads/**")
                .addResourceLocations("file:" + absolutePath);
    }

    @Autowired
    private TenantInterceptor tenantInterceptor;

    @Autowired private ModuleSecurityInterceptor moduleSecurityInterceptor;

    @Autowired private PasswordChangeInterceptor passwordChangeInterceptor;

    @Autowired private com.logicielpourtous.site.features.audit.PageVisitInterceptor pageVisitInterceptor;

    @Bean
    public WebServerFactoryCustomizer<TomcatServletWebServerFactory> tomcatMultipartCustomizer() {
        return factory -> factory.addConnectorCustomizers(connector ->
                connector.setMaxPartCount(-1));
    }

    /**
     * Gardes du noyau appliqués aux pages des plugins ({@code /p/**}), dont le mapping est celui du plugin et non celui
     * du cœur : le contexte de tenant, puis l'obligation de changer un mot de passe temporaire (mêmes beans et même
     * ordre que dans {@link #addInterceptors}). Injecté par {@code RoutagePlugins}.
     */
    @Bean("interceptorPagesPlugins")
    public org.springframework.web.servlet.HandlerInterceptor interceptorPagesPlugins() {
        return new org.springframework.web.servlet.HandlerInterceptor() {
            @Override
            public boolean preHandle(jakarta.servlet.http.HttpServletRequest request,
                    jakarta.servlet.http.HttpServletResponse response, Object handler) throws Exception {
                tenantInterceptor.preHandle(request, response, handler);
                if (!passwordChangeInterceptor.preHandle(request, response, handler)) {
                    // Refusé : afterCompletion ne sera pas appelé pour cet intercepteur, on libère le tenant ici.
                    tenantInterceptor.afterCompletion(request, response, handler, null);
                    return false;
                }
                return true;
            }

            @Override
            public void afterCompletion(jakarta.servlet.http.HttpServletRequest request,
                    jakarta.servlet.http.HttpServletResponse response, Object handler, Exception ex) throws Exception {
                tenantInterceptor.afterCompletion(request, response, handler, ex);
            }
        };
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(tenantInterceptor).order(1)
                .addPathPatterns("/**")
                .excludePathPatterns("/css/**", "/js/**", "/img/**", "/uploads/**",
                                     "/favicon.ico", "/ws/**");
        registry.addInterceptor(moduleSecurityInterceptor).order(2)
                .addPathPatterns("/intra/**");
        registry.addInterceptor(pageVisitInterceptor).order(4)
                .addPathPatterns("/intra/**", "/espace/**", "/admin/**")
                .excludePathPatterns("/api/**");
        registry.addInterceptor(passwordChangeInterceptor).order(3)
                .addPathPatterns("/**")
                .excludePathPatterns("/css/**", "/js/**", "/img/**", "/uploads/**", "/favicon.ico",
                                     "/webjars/**", "/ws/**", "/change-password", "/change-password/**",
                                     "/logout", "/error");
    }
}