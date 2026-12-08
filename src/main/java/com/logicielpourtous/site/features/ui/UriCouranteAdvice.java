package com.logicielpourtous.site.features.ui;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/** Adresse de la requête courante, pour que les menus des gabarits marquent le lien actif. */
@ControllerAdvice
public class UriCouranteAdvice {

    @ModelAttribute("currentUri")
    public String currentUri(HttpServletRequest requete) {
        return requete.getRequestURI();
    }
}
