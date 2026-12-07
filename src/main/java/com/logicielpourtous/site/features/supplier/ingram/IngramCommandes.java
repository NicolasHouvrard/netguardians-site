package com.logicielpourtous.site.features.supplier.ingram;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Modeles JSON des commandes Ingram Micro (creation, recherche, detail v6.1).
 * Limites aux champs lus par l'application ou affiches dans intra/orders/ingram-detail.html ;
 * types identiques a ceux de l'ancien SDK (Double pour les montants du detail, etc.).
 */
public final class IngramCommandes {

    private IngramCommandes() {
    }

    // ── Creation (POST /resellers/v6/orders) ───────────────────────────────────

    /** Corps de creation : ordre des champs et listes vides identiques a l'ancien SDK. */
    public static class OrderCreateRequest {
        private String customerOrderNumber;
        private String notes;
        private Boolean acceptBackOrder;
        private ShipToInfoRequest shipToInfo;
        private List<OrderLineRequest> lines = new ArrayList<>();
        private final List<Object> additionalAttributes = new ArrayList<>();

        public String getCustomerOrderNumber() { return customerOrderNumber; }
        public void setCustomerOrderNumber(String v) { this.customerOrderNumber = v; }
        public String getNotes() { return notes; }
        public void setNotes(String v) { this.notes = v; }
        public Boolean getAcceptBackOrder() { return acceptBackOrder; }
        public void setAcceptBackOrder(Boolean v) { this.acceptBackOrder = v; }
        public ShipToInfoRequest getShipToInfo() { return shipToInfo; }
        public void setShipToInfo(ShipToInfoRequest v) { this.shipToInfo = v; }
        public List<OrderLineRequest> getLines() { return lines; }
        public void setLines(List<OrderLineRequest> v) { this.lines = v; }
    }

    public static class ShipToInfoRequest {
        private String contact;
        private String companyName;
        private String name1;
        private String addressLine1;
        private String addressLine2;
        private String city;
        private String postalCode;
        private String countryCode;
        private String phoneNumber;

        public void setContact(String v) { this.contact = v; }
        public void setCompanyName(String v) { this.companyName = v; }
        public void setName1(String v) { this.name1 = v; }
        public void setAddressLine1(String v) { this.addressLine1 = v; }
        public void setAddressLine2(String v) { this.addressLine2 = v; }
        public void setCity(String v) { this.city = v; }
        public void setPostalCode(String v) { this.postalCode = v; }
        public void setCountryCode(String v) { this.countryCode = v; }
        public void setPhoneNumber(String v) { this.phoneNumber = v; }
        public String getCompanyName() { return companyName; }
        public String getCity() { return city; }
    }

    public static class OrderLineRequest {
        private String customerLineNumber;
        private String ingramPartNumber;
        private Integer quantity;
        private BigDecimal unitPrice;
        private final List<Object> additionalAttributes = new ArrayList<>();
        private final List<Object> warrantyInfo = new ArrayList<>();
        private final List<Object> endUserInfo = new ArrayList<>();

        public void setCustomerLineNumber(String v) { this.customerLineNumber = v; }
        public void setIngramPartNumber(String v) { this.ingramPartNumber = v; }
        public void setQuantity(Integer v) { this.quantity = v; }
        public void setUnitPrice(BigDecimal v) { this.unitPrice = v; }
        public String getIngramPartNumber() { return ingramPartNumber; }
        public Integer getQuantity() { return quantity; }
        public BigDecimal getUnitPrice() { return unitPrice; }
    }

    public static class OrderCreateResponse {
        private String customerOrderNumber;
        private List<CreatedOrder> orders;

        public String getCustomerOrderNumber() { return customerOrderNumber; }
        public List<CreatedOrder> getOrders() { return orders; }

        /** Rendu JSON (utilise dans le message d'erreur quand aucun numero n'est renvoye). */
        @Override
        public String toString() {
            return IngramJson.GSON.toJson(this);
        }
    }

    public static class CreatedOrder {
        private String ingramOrderNumber;

        public String getIngramOrderNumber() { return ingramOrderNumber; }
    }

    // ── Recherche (GET /resellers/v6/orders/search) ────────────────────────────

    public static class OrderSearchResponse {
        private List<FoundOrder> orders;

        public List<FoundOrder> getOrders() { return orders; }
    }

    public static class FoundOrder {
        private String ingramOrderNumber;

        public String getIngramOrderNumber() { return ingramOrderNumber; }
    }

    // ── Detail (GET /resellers/v6.1/orders/{numero}) ───────────────────────────

    public static class OrderDetail {
        private String ingramOrderNumber;
        private String ingramOrderDate;
        private String orderStatus;
        private Double orderTotal;
        private Double orderSubTotal;
        private Double freightCharges;
        private String currencyCode;
        private Double totalWeight;
        private Double totalTax;
        private Double totalFees;
        private String paymentTerms;
        private String notes;
        private Address billToInfo;
        private Address shipToInfo;
        private List<OrderDetailLine> lines;
        private List<MiscellaneousCharge> miscellaneousCharges;

        public String getIngramOrderNumber() { return ingramOrderNumber; }
        public String getIngramOrderDate() { return ingramOrderDate; }
        public String getOrderStatus() { return orderStatus; }
        public Double getOrderTotal() { return orderTotal; }
        public Double getOrderSubTotal() { return orderSubTotal; }
        public Double getFreightCharges() { return freightCharges; }
        public String getCurrencyCode() { return currencyCode; }
        public Double getTotalWeight() { return totalWeight; }
        public Double getTotalTax() { return totalTax; }
        public Double getTotalFees() { return totalFees; }
        public String getPaymentTerms() { return paymentTerms; }
        public String getNotes() { return notes; }
        public Address getBillToInfo() { return billToInfo; }
        public Address getShipToInfo() { return shipToInfo; }
        public List<OrderDetailLine> getLines() { return lines; }
        public List<MiscellaneousCharge> getMiscellaneousCharges() { return miscellaneousCharges; }
    }

    public static class Address {
        private String contact;
        private String companyName;
        private String addressLine1;
        private String addressLine2;
        private String city;
        private String postalCode;
        private String countryCode;
        private String phoneNumber;

        public String getContact() { return contact; }
        public String getCompanyName() { return companyName; }
        public String getAddressLine1() { return addressLine1; }
        public String getAddressLine2() { return addressLine2; }
        public String getCity() { return city; }
        public String getPostalCode() { return postalCode; }
        public String getCountryCode() { return countryCode; }
        public String getPhoneNumber() { return phoneNumber; }
    }

    public static class OrderDetailLine {
        private String lineStatus;
        private String ingramPartNumber;
        private String vendorPartNumber;
        private String vendorName;
        private String partDescription;
        private Double unitPrice;
        private Double extendedPrice;
        private Integer quantityOrdered;

        public String getLineStatus() { return lineStatus; }
        public String getIngramPartNumber() { return ingramPartNumber; }
        public String getVendorPartNumber() { return vendorPartNumber; }
        public String getVendorName() { return vendorName; }
        public String getPartDescription() { return partDescription; }
        public Double getUnitPrice() { return unitPrice; }
        public Double getExtendedPrice() { return extendedPrice; }
        public Integer getQuantityOrdered() { return quantityOrdered; }
    }

    public static class MiscellaneousCharge {
        private String chargeLineReference;
        private String chargeDescription;
        private String chargeAmount;

        public String getChargeLineReference() { return chargeLineReference; }
        public String getChargeDescription() { return chargeDescription; }
        public String getChargeAmount() { return chargeAmount; }
    }
}
