package lab.erp.billing.invoice;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class InvoiceController {

    private final InvoiceService service;

    InvoiceController(InvoiceService service) {
        this.service = service;
    }

    @GetMapping("/api/billing/invoices")
    InvoicePage list(@RequestParam(required = false) InvoiceStatus status,
                     @RequestParam(required = false) UUID contractId,
                     @RequestParam(required = false) UUID customerId,
                     @RequestParam(defaultValue = "0") @Min(0) int page,
                     @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.list(status, contractId, customerId, page, size);
    }

    @GetMapping("/api/billing/invoices/{id}")
    InvoiceResponse get(@PathVariable UUID id, Authentication auth) {
        return service.get(id, auth.getAuthorities().stream()
                .anyMatch(g -> g.getAuthority().equals("ROLE_accountant") || g.getAuthority().equals("ROLE_admin")));
    }

    /** The WAIVER rule in SecurityConfig already checked role and username. */
    @PostMapping("/api/billing/invoices/{id}/fee-waiver")
    InvoiceResponse waive(@PathVariable UUID id, @RequestBody WaiverRequest r, @AuthenticationPrincipal Jwt jwt) {
        return service.waive(id, r, jwt.getClaimAsString("preferred_username"));
    }

    /** The WAIVER rule in SecurityConfig already checked role and username. */
    @PostMapping("/api/billing/invoices/{id}/credit-notes")
    ResponseEntity<InvoiceResponse> credit(@PathVariable UUID id, @RequestBody CreditNoteRequest r,
                                           @AuthenticationPrincipal Jwt jwt) {
        InvoiceResponse inv = service.credit(id, r, jwt.getClaimAsString("preferred_username"));
        return ResponseEntity.created(URI.create("/api/billing/invoices/" + id)).body(inv);
    }

    @PostMapping("/api/billing/invoices/{id}/payments")
    ResponseEntity<InvoiceResponse> pay(@PathVariable UUID id, @RequestBody PaymentRequest r,
                                        @AuthenticationPrincipal Jwt jwt) {
        String user = jwt.getClaimAsString("preferred_username");
        if (user == null || user.isBlank()) {
            throw new ErrorResponseException(HttpStatus.FORBIDDEN,
                    ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, "The token has no username"), null);
        }
        InvoiceResponse inv = service.pay(id, r, user);
        return ResponseEntity.created(URI.create("/api/billing/invoices/" + id)).body(inv);
    }
}
