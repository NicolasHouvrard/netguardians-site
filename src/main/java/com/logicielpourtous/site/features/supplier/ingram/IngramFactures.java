package com.logicielpourtous.site.features.supplier.ingram;

import java.math.BigDecimal;
import java.util.List;

/**
 * Modeles JSON des factures Ingram Micro (recherche v6, detail v6.1).
 * Limites aux champs lus par IngramInvoiceService ou affiches dans
 * intra/supplier-invoices/ingram-preview.html ; types identiques a l'ancien SDK.
 */
public final class IngramFactures {

    private IngramFactures() {
    }

    /** Reponse de GET /resellers/v6/invoices. */
    public static class InvoiceSearchResponse {
        private List<InvoiceSummary> invoices;

        public List<InvoiceSummary> getInvoices() { return invoices; }
    }

    public static class InvoiceSummary {
        private String invoiceNumber;
        private String invoiceStatus;
        private String invoiceDate;
        private String invoiceDueDate;
        private BigDecimal invoicedAmountDue;
        private String customerOrderNumber;
        private BigDecimal invoiceAmountInclTax;

        public String getInvoiceNumber() { return invoiceNumber; }
        public String getInvoiceStatus() { return invoiceStatus; }
        public String getInvoiceDate() { return invoiceDate; }
        public String getInvoiceDueDate() { return invoiceDueDate; }
        public BigDecimal getInvoicedAmountDue() { return invoicedAmountDue; }
        public String getCustomerOrderNumber() { return customerOrderNumber; }
        public BigDecimal getInvoiceAmountInclTax() { return invoiceAmountInclTax; }
    }

    /** Reponse de GET /resellers/v6.1/invoices/{numero}. */
    public static class InvoiceDetail {
        private String notes;
        private Summary summary;

        public String getNotes() { return notes; }
        public Summary getSummary() { return summary; }
    }

    public static class Summary {
        private Totals totals;

        public Totals getTotals() { return totals; }
    }

    public static class Totals {
        private Double netInvoiceAmount;
        private Double totalTaxAmount;
        private Double invoicedAmountDue;

        public Double getNetInvoiceAmount() { return netInvoiceAmount; }
        public Double getTotalTaxAmount() { return totalTaxAmount; }
        public Double getInvoicedAmountDue() { return invoicedAmountDue; }
    }
}
