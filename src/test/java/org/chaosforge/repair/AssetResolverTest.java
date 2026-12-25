package org.chaosforge.repair;

import org.chaosforge.repair.domain.Asset;
import org.chaosforge.repair.ledger.AssetResolver;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** task.json id=6：唯一命中、多命中拒绝并返回候选、零命中、缺字段与报废不可用。 */
class AssetResolverTest {

    private static Asset asset(String code, String name, String model, String deptCode, String deptName, String status) {
        return new Asset(code, name, model, deptCode, deptName, "ICU-3床", "2027-01-01", "", status);
    }

    @Test
    void uniqueHitBindsAsset() {
        Asset only = asset("AST-1", "监护仪", "M-12", "ICU", "重症医学科", "active");
        AssetResolver.Resolution r = new AssetResolver().resolve("AST-1", List.of(only));
        assertEquals(AssetResolver.Status.UNIQUE, r.status());
        assertTrue(r.accepted());
        assertEquals("AST-1", r.asset().assetCode());
    }

    @Test
    void ambiguousHitRejectsAndReturnsCandidates() {
        Asset a = asset("AST-1", "监护仪", "M-12", "ICU", "重症医学科", "active");
        Asset b = asset("AST-2", "监护仪", "M-13", "CCU", "心内科监护室", "active");
        AssetResolver.Resolution r = new AssetResolver().resolve("监护仪", List.of(a, b));
        assertEquals(AssetResolver.Status.AMBIGUOUS, r.status());
        assertFalse(r.accepted());
        assertEquals(2, r.candidates().size());
        assertNull(r.asset(), "选定前不得绑定资产，更不得启动流程实例");
        assertTrue(r.detail().contains("须医工选定"));
    }

    @Test
    void zeroHitAndUnusableRecordsAreExplicit() {
        AssetResolver resolver = new AssetResolver();
        Asset only = asset("AST-1", "监护仪", "M-12", "ICU", "重症医学科", "active");
        AssetResolver.Resolution none = resolver.resolve("呼吸机", List.of(only));
        assertEquals(AssetResolver.Status.NONE, none.status());
        assertTrue(none.detail().contains("未匹配到资产"));

        Asset missingDept = new Asset("AST-3", "监护仪", "M-12", "ICU", "", "ICU-3床", "2027-01-01", "", "active");
        assertEquals(AssetResolver.Status.UNUSABLE, resolver.resolve("AST-3", List.of(missingDept)).status());

        Asset scrapped = asset("AST-4", "监护仪", "M-12", "ICU", "重症医学科", "scrapped");
        AssetResolver.Resolution r = resolver.resolve("AST-4", List.of(scrapped));
        assertEquals(AssetResolver.Status.UNUSABLE, r.status());
        assertTrue(r.detail().contains("报废"));
    }
}
