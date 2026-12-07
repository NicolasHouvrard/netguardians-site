package com.logicielpourtous.site.features.supplier.ingram;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Modeles JSON du catalogue Ingram Micro (recherche produits, prix et disponibilite).
 * Limites aux champs effectivement lus ou envoyes par l'application ; les noms de champs
 * sont ceux de l'API (identiques aux noms serialises de l'ancien SDK).
 */
public final class IngramCatalogue {

    private IngramCatalogue() {
    }

    /** Reponse de GET /resellers/v6/catalog. */
    public static class ProductSearchResponse {
        private Integer recordsFound;
        private List<CatalogItem> catalog;
        private String nextPage;

        public Integer getRecordsFound() { return recordsFound; }
        public List<CatalogItem> getCatalog() { return catalog; }
        public String getNextPage() { return nextPage; }
    }

    /** Element de la liste {@code catalog}. */
    public static class CatalogItem {
        private String description;
        private String category;
        private String subCategory;
        private String productType;
        private String ingramPartNumber;
        private String vendorPartNumber;
        private String upcCode;
        private String vendorName;
        private String extraDescription;
        private String authorizedToPurchase;

        public String getDescription() { return description; }
        public String getCategory() { return category; }
        public String getSubCategory() { return subCategory; }
        public String getProductType() { return productType; }
        public String getIngramPartNumber() { return ingramPartNumber; }
        public String getVendorPartNumber() { return vendorPartNumber; }
        public String getUpcCode() { return upcCode; }
        public String getVendorName() { return vendorName; }
        public String getExtraDescription() { return extraDescription; }
        public String getAuthorizedToPurchase() { return authorizedToPurchase; }
    }

    /**
     * Corps de POST /resellers/v6/catalog/priceandavailability. L'ordre des champs et les listes
     * vides reproduisent a l'identique le JSON qu'envoyait l'ancien SDK.
     */
    public static class PriceAndAvailabilityRequest {
        private final List<Object> availabilityByWarehouse = new ArrayList<>();
        private final List<PriceAndAvailabilityProduct> products;
        private final List<Object> additionalAttributes = new ArrayList<>();

        public PriceAndAvailabilityRequest(List<PriceAndAvailabilityProduct> products) {
            this.products = products;
        }

        public List<PriceAndAvailabilityProduct> getProducts() { return products; }
    }

    public static class PriceAndAvailabilityProduct {
        private final String ingramPartNumber;
        private final String quantityRequested;
        private final List<Object> additionalAttributes = new ArrayList<>();

        public PriceAndAvailabilityProduct(String ingramPartNumber, String quantityRequested) {
            this.ingramPartNumber = ingramPartNumber;
            this.quantityRequested = quantityRequested;
        }

        public String getIngramPartNumber() { return ingramPartNumber; }
        public String getQuantityRequested() { return quantityRequested; }
    }

    /** Element de la reponse (tableau JSON) de priceandavailability. */
    public static class PriceAndAvailability {
        private String productStatusCode;
        private String productStatusMessage;
        private String ingramPartNumber;
        private String vendorPartNumber;
        private Availability availability;
        private Pricing pricing;

        public String getProductStatusCode() { return productStatusCode; }
        public String getProductStatusMessage() { return productStatusMessage; }
        public String getIngramPartNumber() { return ingramPartNumber; }
        public String getVendorPartNumber() { return vendorPartNumber; }
        public Availability getAvailability() { return availability; }
        public Pricing getPricing() { return pricing; }
    }

    public static class Availability {
        private Integer totalAvailability;

        public Integer getTotalAvailability() { return totalAvailability; }
    }

    public static class Pricing {
        private BigDecimal customerPrice;

        public BigDecimal getCustomerPrice() { return customerPrice; }
    }
}
