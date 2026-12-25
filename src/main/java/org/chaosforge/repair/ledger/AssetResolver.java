package org.chaosforge.repair.ledger;

import org.chaosforge.repair.domain.Asset;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 资产候选匹配：唯一命中才绑定；多命中给候选并拒绝，零命中明确报未匹配。 */
public final class AssetResolver {

    public enum Status { UNIQUE, AMBIGUOUS, NONE, UNUSABLE }

    public record Resolution(Status status, Asset asset, List<Asset> candidates, String detail) {
        public boolean accepted() {
            return status == Status.UNIQUE;
        }
    }

    public Resolution resolve(String hint, List<Asset> assets) {
        String q = hint == null ? "" : hint.trim().toLowerCase(Locale.ROOT);
        List<Asset> matches = new ArrayList<>();
        for (Asset a : assets) {
            if (matches(a, q)) {
                matches.add(a);
            }
        }
        if (matches.isEmpty()) {
            return new Resolution(Status.NONE, null, List.of(), "未匹配到资产：" + hint);
        }
        if (matches.size() > 1) {
            return new Resolution(Status.AMBIGUOUS, null, List.copyOf(matches),
                    "命中 " + matches.size() + " 台资产，须医工选定后才能启动流程实例");
        }
        Asset only = matches.get(0);
        if (!only.usable()) {
            return new Resolution(Status.UNUSABLE, null, List.of(only),
                    "资产记录不可用：" + String.join("、", only.invalidityReasons()));
        }
        if ("scrapped".equalsIgnoreCase(only.status())) {
            return new Resolution(Status.UNUSABLE, null, List.of(only), "资产已报废，禁止绑定");
        }
        return new Resolution(Status.UNIQUE, only, List.of(only), "唯一命中：" + only.assetCode());
    }

    private boolean matches(Asset a, String q) {
        if (q.isEmpty()) {
            return false;
        }
        return contains(a.assetCode(), q) || contains(a.assetName(), q) || contains(a.modelCode(), q)
                || contains(a.deptCode(), q) || contains(a.deptName(), q) || contains(a.installSite(), q);
    }

    private static boolean contains(String value, String q) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(q);
    }
}
