package lab.erp.contract.contract;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

record CancelRequest(@NotNull Long version, @NotBlank @Size(max = 500) String reason) {}
