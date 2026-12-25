package org.chaosforge.repair.domain;

import java.util.ArrayList;
import java.util.List;

/** 资产台账读回的 9 个权威字段。 */
public record Asset(
        String assetCode, String assetName, String modelCode, String deptCode, String deptName,
        String installSite, String warrantyExpireDate, String serviceContractNo, String status) {

    public List<String> invalidityReasons() {
        List<String> reasons = new ArrayList<>();
        if (assetCode == null || assetCode.isBlank()) {
            reasons.add("asset_code 缺失");
        }
        if (assetName == null || assetName.isBlank()) {
            reasons.add("asset_name 缺失");
        }
        if (deptCode == null || deptCode.isBlank()) {
            reasons.add("dept_code 缺失");
        }
        if (deptName == null || deptName.isBlank()) {
            reasons.add("dept_name 缺失");
        }
        if (status == null || status.isBlank()) {
            reasons.add("status 缺失");
        }
        return reasons;
    }

    public boolean usable() {
        return invalidityReasons().isEmpty();
    }
}
