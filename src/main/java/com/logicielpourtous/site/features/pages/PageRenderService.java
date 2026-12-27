package com.logicielpourtous.site.features.pages;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.logicielpourtous.site.features.auth.CustomUserDetails;
import com.logicielpourtous.site.features.customers.Contact;
import com.logicielpourtous.site.features.customers.ContactRepository;
import com.logicielpourtous.site.features.pages.widget.PublicWidget;
import com.logicielpourtous.site.features.pages.widget.WidgetRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import com.logicielpourtous.site.features.commun.WidgetsPublicsPlugins;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

@Service
public class PageRenderService {

    private static final Logger log = LoggerFactory.getLogger(PageRenderService.class);

    private final ObjectMapper objectMapper;
    private final WidgetRegistry widgetRegistry;
    private final SpringTemplateEngine templateEngine;
    private final ContactRepository contactRepository;
    private final ObjectProvider<WidgetsPublicsPlugins> widgetsPlugins;

    public PageRenderService(ObjectMapper objectMapper,
                             WidgetRegistry widgetRegistry,
                             SpringTemplateEngine templateEngine,
                             ContactRepository contactRepository,
                             ObjectProvider<WidgetsPublicsPlugins> widgetsPlugins) {
        this.objectMapper = objectMapper;
        this.widgetRegistry = widgetRegistry;
        this.templateEngine = templateEngine;
        this.contactRepository = contactRepository;
        this.widgetsPlugins = widgetsPlugins;
    }

    public List<RenderedBlock> renderBlocks(List<PageBlock> blocks) {
        List<RenderedBlock> result = new ArrayList<>();
        for (PageBlock block : blocks) {
            Map<String, Object> contentMap = parseContent(block.getContent());
            String widgetHtml = null;
            if (block.getBlockType() == BlockType.WIDGET) {
                String widgetId = String.valueOf(contentMap.getOrDefault("widgetId", ""));
                widgetHtml = renderWidget(widgetId, Collections.emptyMap());
            }
            result.add(new RenderedBlock(block, contentMap, widgetHtml));
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseContent(String json) {
        if (json == null || json.isBlank()) {
            return Collections.emptyMap();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            log.warn("Failed to parse block content JSON: {}", e.getMessage());
            return Collections.emptyMap();
        }
    }

    /** Forme d'un identifiant global de widget de plugin : {@code <plugin>:<id>} (seconde barrière, la même que la plateforme). */
    private static final Pattern ID_WIDGET_PLUGIN = Pattern.compile("^[a-z][a-z0-9_]{0,39}:[a-z][a-z0-9-]{0,39}$");

    private static final String WIDGET_PLUGIN_VIDE = "<div class=\"widget-plugin-vide\" hidden></div>";

    /**
     * Conteneur d'un widget de plugin, construit par le coeur : le plugin ne fournit que des valeurs, toutes échappées
     * ici. Un identifiant mal formé, inconnu ou inactif donne un conteneur caché, sans message technique. Aucun
     * paramètre n'est transmis au plugin.
     */
    private String renderWidgetPlugin(String widgetId) {
        if (widgetId == null || !ID_WIDGET_PLUGIN.matcher(widgetId).matches()) {
            return WIDGET_PLUGIN_VIDE;
        }
        try {
            WidgetsPublicsPlugins fournisseur = widgetsPlugins.getIfAvailable();
            if (fournisseur == null) {
                return WIDGET_PLUGIN_VIDE;
            }
            return fournisseur.trouver(widgetId)
                    .map(w -> "<div class=\"widget-plugin\" data-ext-echec=\"retirer\" hx-get=\""
                            + HtmlUtils.htmlEscape(w.urlAffichage())
                            + "\" hx-trigger=\"load\" hx-swap=\"outerHTML\" aria-busy=\"true\"></div>")
                    .orElse(WIDGET_PLUGIN_VIDE);
        } catch (RuntimeException e) {
            log.warn("Widget de plugin ignoré : {}", e.getClass().getSimpleName());
            return WIDGET_PLUGIN_VIDE;
        }
    }

    public String renderWidget(String widgetId, Map<String, String> params) {
        if (widgetId != null && widgetId.indexOf(':') >= 0) {
            return renderWidgetPlugin(widgetId);
        }
        PublicWidget widget = widgetRegistry.get(widgetId);
        if (widget == null) {
            return "<div class=\"alert alert-warning\"><i class=\"fas fa-exclamation-triangle me-2\"></i>"
                    + "Widget introuvable : <code>" + HtmlUtils.htmlEscape(String.valueOf(widgetId)) + "</code></div>";
        }
        try {
            Context ctx = new Context(Locale.FRENCH);
            Map<String, Object> data = widget.getData(params);
            data.forEach(ctx::setVariable);

            // Injecter l'utilisateur connecté si disponible
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken)
                    && auth.getPrincipal() instanceof CustomUserDetails loggedUser) {
                ctx.setVariable("loggedUser", loggedUser);
                contactRepository.findFirstByEmail(loggedUser.getUsername())
                        .ifPresent(c -> ctx.setVariable("contact", c));
            }

            return templateEngine.process("widgets/" + widgetId, ctx);
        } catch (Exception e) {
            log.error("Error rendering widget {}: {}", widgetId, e.getMessage(), e);
            return "<div class=\"alert alert-danger\">Erreur lors du rendu du widget : " + HtmlUtils.htmlEscape(widgetId) + "</div>";
        }
    }
}
