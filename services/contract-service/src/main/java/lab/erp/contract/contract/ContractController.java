package lab.erp.contract.contract;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ContractController {

    private final ContractService service;

    ContractController(ContractService service) {
        this.service = service;
    }

    @PostMapping("/api/contracts")
    ResponseEntity<ContractResponse> prepare(@RequestBody PrepareRequest r, @AuthenticationPrincipal Jwt jwt) {
        ContractResponse c = service.prepare(r, username(jwt));
        return ResponseEntity.created(URI.create("/api/contracts/" + c.id())).body(c);
    }

    @GetMapping("/api/contracts/{id}")
    ContractResponse get(@PathVariable UUID id) {
        return service.get(id);
    }

    @PostMapping("/api/contracts/{id}/cancel")
    ContractResponse cancel(@PathVariable UUID id, @RequestBody CancelRequest r, @AuthenticationPrincipal Jwt jwt) {
        return service.cancel(id, r, username(jwt));
    }

    @PostMapping("/api/contracts/{id}/sign")
    ResponseEntity<ContractResponse> sign(@PathVariable UUID id, @RequestBody SignRequest r,
                                          @AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.accepted().body(service.sign(id, r, username(jwt)));
    }

    @PostMapping("/api/contracts/{id}/buyout")
    ResponseEntity<ContractResponse> buyout(@PathVariable UUID id, @RequestBody BuyoutRequest r,
                                            @AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.accepted().body(service.buyout(id, r, username(jwt)));
    }

    @GetMapping("/api/contracts")
    ContractPage list(@RequestParam(required = false) ContractStatus status,
                      @RequestParam(required = false) UUID customerId,
                      @RequestParam(required = false) UUID applicationId,
                      @RequestParam(defaultValue = "0") @Min(0) int page,
                      @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.list(status, customerId, applicationId, page, size);
    }

    private static String username(Jwt jwt) {
        String user = jwt.getClaimAsString("preferred_username");
        if (user == null || user.isBlank()) {
            throw new ErrorResponseException(HttpStatus.FORBIDDEN,
                    ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, "The token has no username"), null);
        }
        return user;
    }
}
