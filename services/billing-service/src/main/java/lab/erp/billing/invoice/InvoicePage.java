package lab.erp.billing.invoice;

import java.util.List;

record InvoicePage(List<InvoiceResponse> items, int page, int size, long total) {}
