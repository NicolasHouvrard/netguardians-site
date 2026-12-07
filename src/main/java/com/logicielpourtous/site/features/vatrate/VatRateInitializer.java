package com.logicielpourtous.site.features.vatrate;

import java.math.BigDecimal;

import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.logicielpourtous.site.features.customers.Customer;

/** Semis des taux de TVA par defaut. Partira avec le paquet vatrate. */
@Configuration
public class VatRateInitializer {

    @Bean
    CommandLineRunner initVatRates(VatRateRepository repo) {
        return args -> {
            seedVatRate(repo, "Taux normal",          new BigDecimal("20.00"), Customer.FiscalZone.FRANCE,     true);
            seedVatRate(repo, "Taux intermédiaire",   new BigDecimal("10.00"), Customer.FiscalZone.FRANCE,     false);
            seedVatRate(repo, "Taux réduit",          new BigDecimal("5.50"),  Customer.FiscalZone.FRANCE,     false);
            seedVatRate(repo, "Taux super-réduit",    new BigDecimal("2.10"),  Customer.FiscalZone.FRANCE,     false);
            seedVatRate(repo, "Autoliquidation",      new BigDecimal("0.00"),  Customer.FiscalZone.EU,         true);
            seedVatRate(repo, "Exportation",          new BigDecimal("0.00"),  Customer.FiscalZone.OUTSIDE_EU, true);
        };
    }

    private void seedVatRate(VatRateRepository repo, String name, BigDecimal rate,
                              Customer.FiscalZone zone, boolean isDefault) {
        if (!repo.existsByName(name)) {
            VatRate vr = new VatRate();
            vr.setName(name);
            vr.setRate(rate);
            vr.setZone(zone);
            vr.setDefault(isDefault);
            repo.save(vr);
        }
    }
}
