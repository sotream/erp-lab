package lab.erp.customer.application;

import java.util.List;

public record ApplicationPage(List<ApplicationResponse> items, int page, int size, long total) {}
