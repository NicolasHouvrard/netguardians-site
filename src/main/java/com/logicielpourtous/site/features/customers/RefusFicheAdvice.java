package com.logicielpourtous.site.features.customers;

import java.io.IOException;

import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;

import com.logicielpourtous.site.features.clients.AccesRefuseException;

import jakarta.servlet.http.HttpServletResponse;

/**
 * Refus d'acces a une fiche, pour tous les ecrans de fiches : 404, strictement le meme pour une fiche inconnue et pour
 * une fiche hors perimetre (les deux levent la meme exception avant toute lecture), page d'erreur 404 comprise.
 */
@ControllerAdvice(assignableTypes = { CustomerController.class, PublicCustomerController.class, ContactController.class,
        SiteController.class })
class RefusFicheAdvice {

    @ExceptionHandler(AccesRefuseException.class)
    void ficheRefusee(HttpServletResponse response) throws IOException {
        response.sendError(HttpServletResponse.SC_NOT_FOUND);
    }

}
