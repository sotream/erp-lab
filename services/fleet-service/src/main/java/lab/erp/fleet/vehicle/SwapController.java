package lab.erp.fleet.vehicle;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SwapController {

    private final VehicleSwaps swaps;

    SwapController(VehicleSwaps swaps) {
        this.swaps = swaps;
    }

    @GetMapping("/api/fleet/swaps/{id}")
    SwapResponse get(@PathVariable String id) {
        return swaps.get(id);
    }
}
