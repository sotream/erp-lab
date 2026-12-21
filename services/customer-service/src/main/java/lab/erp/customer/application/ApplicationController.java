package lab.erp.customer.application;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponseException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.BindException;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/applications")
class ApplicationController {

    private final ApplicationService service;

    ApplicationController(ApplicationService service) {
        this.service = service;
    }

    @PostMapping
    ResponseEntity<ApplicationResponse> submit(@Valid @RequestBody ApplicationRequest r, BindingResult errors)
            throws BindException {
        if (errors.hasErrors()) throw new BindException(errors);
        ApplicationResponse body = service.submit(r);
        return ResponseEntity.created(URI.create("/api/applications/" + body.id())).body(body);
    }

    @PostMapping("/{id}/decision")
    ApplicationResponse decide(@PathVariable String id, @Valid @RequestBody DecisionRequest r, BindingResult errors,
                               @AuthenticationPrincipal Jwt jwt) throws BindException {
        if (errors.hasErrors()) throw new BindException(errors);
        String user = jwt.getClaimAsString("preferred_username");
        if (user == null || user.isBlank()) {
            throw new ErrorResponseException(HttpStatus.FORBIDDEN,
                    ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, "The token has no username"), null);
        }
        return service.decide(id, r, user);
    }

    @GetMapping("/{id}")
    ApplicationResponse get(@PathVariable String id) {
        return service.get(id);
    }

    @GetMapping
    ApplicationPage list(
            @RequestParam(required = false) ApplicationStatus status,
            @RequestParam(required = false) UUID customerId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.list(status, customerId, page, size);
    }
}
