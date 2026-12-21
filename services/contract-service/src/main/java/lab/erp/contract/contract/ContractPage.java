package lab.erp.contract.contract;

import java.util.List;

record ContractPage(List<ContractResponse> items, int page, int size, long total) {}
