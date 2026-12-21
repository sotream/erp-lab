package lab.erp.fleet.vehicle;

public enum VehicleStatus {
    IN_STOCK, LEASED, IN_SERVICE, SOLD;

    /** Where a car goes when it leaves a lease after an inspection: damaged cars go to service. */
    public static VehicleStatus afterInspection(int damageLines) {
        return damageLines > 0 ? IN_SERVICE : IN_STOCK;
    }

    /** LEASED is reserved for contracts, so the API never moves into or out of it. SOLD is final. */
    boolean canMoveTo(VehicleStatus target) {
        return switch (this) {
            case IN_STOCK -> target == IN_SERVICE || target == SOLD;
            case IN_SERVICE -> target == IN_STOCK;
            default -> false;
        };
    }
}
