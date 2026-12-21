package lab.erp.fleet.messaging;

import java.time.LocalDate;
import java.util.UUID;

/** A validated command from Contracts; {@code type} is {@code ReserveVehicle}, {@code ReleaseVehicle} or {@code SellVehicle}. {@code startDate} may be null; {@code buyoutDate} is set for {@code SellVehicle}. */
record VehicleCommand(UUID eventId, String type, UUID contractId, UUID vehicleId, LocalDate startDate, LocalDate buyoutDate) {}
