package lab.erp.contract.contract;

import jakarta.validation.constraints.NotNull;

record SignRequest(@NotNull Long version) {}
