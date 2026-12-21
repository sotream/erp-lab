package lab.erp.customer.customer;

import java.util.List;

public record CustomerPage(List<CustomerResponse> items, int page, int size, long total) {}
