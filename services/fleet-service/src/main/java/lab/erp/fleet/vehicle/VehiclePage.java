package lab.erp.fleet.vehicle;

import java.util.List;

public record VehiclePage(List<VehicleResponse> items, int page, int size, long total) {}
