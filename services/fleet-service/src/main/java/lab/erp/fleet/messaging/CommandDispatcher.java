package lab.erp.fleet.messaging;

import lab.erp.fleet.vehicle.VehicleReservations;
import lab.erp.messaging.ProcessedEvents;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Idempotent consumer: the dedupe row and the business change commit together (ADR 0008). */
@Component
class CommandDispatcher {

    private final ProcessedEvents processed;
    private final VehicleReservations reservations;
    private final Outbox outbox;

    CommandDispatcher(ProcessedEvents processed, VehicleReservations reservations, Outbox outbox) {
        this.outbox = outbox;
        this.processed = processed;
        this.reservations = reservations;
    }

    @Transactional
    void dispatch(VehicleCommand command) {
        if (!processed.markProcessed(command.eventId())) {
            return; // duplicate
        }
        if (command.type().equals("ReleaseVehicle")) {
            reservations.release(command.contractId(), command.vehicleId());
            return;
        }
        if (command.type().equals("SellVehicle")) {
            switch (reservations.sell(command.contractId(), command.vehicleId(), command.buyoutDate())) {
                case SOLD -> outbox.reply("VehicleSold", command.contractId(), command.vehicleId(), null);
                case NOT_FOUND -> outbox.reply("VehicleSaleRejected", command.contractId(), command.vehicleId(), "NOT_FOUND");
                case NOT_HELD -> outbox.reply("VehicleSaleRejected", command.contractId(), command.vehicleId(), "NOT_HELD");
                case RETURNED -> outbox.reply("VehicleSaleRejected", command.contractId(), command.vehicleId(), "RETURNED");
            }
            return;
        }
        switch (reservations.reserve(command.contractId(), command.vehicleId(), command.startDate())) {
            case RESERVED -> outbox.reply("VehicleReserved", command.contractId(), command.vehicleId(), null);
            case NOT_FOUND -> outbox.reply("VehicleReservationRejected", command.contractId(), command.vehicleId(), "NOT_FOUND");
            case NOT_IN_STOCK -> outbox.reply("VehicleReservationRejected", command.contractId(), command.vehicleId(), "NOT_IN_STOCK");
        }
    }
}
