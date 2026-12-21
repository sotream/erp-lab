package lab.erp.contract.contract;

import jakarta.validation.constraints.NotNull;

record BuyoutRequest(@NotNull Long version) {}
