package lab.erp.fleet.vehicle;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ReturnController {

    private final VehicleReturns returns;

    ReturnController(VehicleReturns returns) {
        this.returns = returns;
    }

    @GetMapping("/api/fleet/returns/{id}")
    ReturnResponse get(@PathVariable String id) {
        return returns.get(id);
    }
}
