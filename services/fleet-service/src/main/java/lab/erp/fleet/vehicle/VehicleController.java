package lab.erp.fleet.vehicle;

import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Clock;
import java.time.LocalDate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

@RestController
@RequestMapping("/api/fleet/vehicles")
class VehicleController {

    private final VehicleService service;
    private final VehicleReturns returns;
    private final VehicleSwaps swaps;
    private final Clock clock;

    VehicleController(VehicleService service, VehicleReturns returns, VehicleSwaps swaps, Clock clock) {
        this.service = service;
        this.returns = returns;
        this.swaps = swaps;
        this.clock = clock;
    }

    @PostMapping
    ResponseEntity<VehicleResponse> register(@Valid @RequestBody VehicleRequest request, BindingResult errors)
            throws BindException {
        int maxYear = LocalDate.now(clock).getYear() + 1;
        if (request.year() != null && request.year() > maxYear) {
            errors.rejectValue("year", "max", "must be at most " + maxYear);
        }
        if (errors.hasErrors()) throw new BindException(errors);
        VehicleResponse body = VehicleResponse.of(service.register(request));
        return ResponseEntity.created(URI.create("/api/fleet/vehicles/" + body.id())).body(body);
    }

    @GetMapping("/{id}")
    VehicleResponse get(@PathVariable String id) {
        return VehicleResponse.of(service.get(id));
    }

    @GetMapping
    VehiclePage list(
            @RequestParam(required = false) VehicleStatus status,
            @RequestParam(required = false) BigDecimal minListPrice,
            @RequestParam(required = false) BigDecimal maxListPrice,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            HttpServletRequest request) {
        for (var name : new String[] {"minListPrice", "maxListPrice"}) {
            String raw = request.getParameter(name);
            if (raw != null && raw.matches(".*[eE+].*")) { // BigDecimal accepts exponents and a plus sign
                throw VehicleService.problem(HttpStatus.BAD_REQUEST, name + " must be a plain decimal");
            }
        }
        for (var p : new BigDecimal[] {minListPrice, maxListPrice}) {
            if (p != null && (p.signum() < 0 || p.scale() < 0 || p.scale() > 2)) {
                throw VehicleService.problem(HttpStatus.BAD_REQUEST,
                        "List price filters must be plain decimals of at least 0 with at most 2 decimals");
            }
        }
        if (minListPrice != null && maxListPrice != null && minListPrice.compareTo(maxListPrice) > 0) {
            throw VehicleService.problem(HttpStatus.BAD_REQUEST,
                    "minListPrice is above maxListPrice");
        }
        return service.list(status, minListPrice, maxListPrice, page, size);
    }

    @PostMapping("/{id}/status")
    VehicleResponse status(@PathVariable String id, @Valid @RequestBody StatusRequest request) {
        return VehicleResponse.of(service.changeStatus(id, request.status(), request.version()));
    }

    @PostMapping("/{id}/mileage")
    VehicleResponse mileage(@PathVariable String id, @Valid @RequestBody MileageRequest request) {
        return VehicleResponse.of(service.recordMileage(id, request.mileageKm(), request.version()));
    }

    /** The role and the username claim are checked in SecurityConfig, before the body is read. */
    @PostMapping("/{id}/return")
    ResponseEntity<ReturnResponse> record(@PathVariable String id, @Valid @RequestBody ReturnRequest request,
                                          BindingResult errors, @AuthenticationPrincipal Jwt jwt) throws BindException {
        plainAmounts(request.damages(), errors);
        ReturnResponse body = returns.record(id, request, jwt.getClaimAsString("preferred_username"));
        return ResponseEntity.created(URI.create("/api/fleet/returns/" + body.id())).body(body);
    }

    /** Same rules as the return: role and username claim in SecurityConfig, then shape, then the checks. */
    @PostMapping("/{id}/swap")
    ResponseEntity<SwapResponse> swap(@PathVariable String id, @Valid @RequestBody SwapRequest request,
                                      BindingResult errors, @AuthenticationPrincipal Jwt jwt) throws BindException {
        plainAmounts(request.damages(), errors);
        SwapResponse body = swaps.record(id, request, jwt.getClaimAsString("preferred_username"));
        return ResponseEntity.created(URI.create("/api/fleet/swaps/" + body.id())).body(body);
    }

    /** "1e3" parses to a negative scale; the contract is a plain decimal. Rejected without the value. */
    private static void plainAmounts(java.util.List<DamageLine> damages, BindingResult errors) throws BindException {
        for (int i = 0; damages != null && i < damages.size(); i++) {
            DamageLine d = damages.get(i);
            if (d != null && d.amount() != null && d.amount().scale() < 0) {
                errors.addError(new FieldError(errors.getObjectName(), "damages[" + i + "].amount", "must be a plain decimal"));
            }
        }
        if (errors.hasErrors()) throw new BindException(errors);
    }
}
