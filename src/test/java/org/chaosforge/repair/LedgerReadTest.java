package org.chaosforge.repair;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.connector.FieldMapper;
import org.chaosforge.repair.connector.HttpTransport;
import org.chaosforge.repair.connector.RetryPolicy;
import org.chaosforge.repair.ledger.AssetResolver;
import org.chaosforge.repair.ledger.EquipmentLedgerClient;
import org.chaosforge.repair.store.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** task.json id=32：唯一命中、多命中拒绝、零命中、缺字段不可用、请求失败不误判。 */
class LedgerReadTest {

    @TempDir
    Path temp;

    private static final String ASSETS = """
            [{"asset_code":"AST-1","asset_name":"监护仪A","model_code":"MX-1","dept_code":"ICU",
              "dept_name":"重症医学科","install_site":"3床","warranty_expire_date":"2027-01-01",
              "service_contract_no":"SC-1","status":"in_service"},
             {"asset_code":"AST-2","asset_name":"监护仪B","model_code":"MX-2","dept_code":"ICU",
              "dept_name":"重症医学科","install_site":"4床","status":"in_service"},
             {"asset_code":"AST-3","asset_name":"监护仪C","dept_code":"ICU","status":"in_service"}]
            """;

    @Test
    void readResolutionAndFailureAreExplicit() throws Exception {
        try (TestHttpServer server = new TestHttpServer((r, status) -> {
            if (r.path().contains("fail")) {
                status[0] = 500;
                return "{\"error\":\"down\"}";
            }
            return ASSETS;
        }); Db db = TestDb.open(temp)) {
            var config = new AppConfig(Map.of(AppConfig.EQUIPMENT_BASE_URL, server.url(),
                    AppConfig.EQUIPMENT_TOKEN, "t"));
            var client = new EquipmentLedgerClient(config, new HttpTransport(), new RetryPolicy(1, 1, false),
                    new FieldMapper(Path.of("config/field-mapping.yaml")), db);
            var resolver = new AssetResolver();
            assertEquals(AssetResolver.Status.UNIQUE, resolver.resolve("AST-1", client.listAssets("AST-1")).status());
            assertEquals(AssetResolver.Status.AMBIGUOUS, resolver.resolve("监护仪", client.listAssets("监护仪")).status());
            assertEquals(AssetResolver.Status.NONE, resolver.resolve("呼吸机", client.listAssets("呼吸机")).status());
            assertEquals(AssetResolver.Status.UNUSABLE, resolver.resolve("AST-3", client.listAssets("AST-3")).status());
            assertThrows(EquipmentLedgerClient.LedgerException.class, () -> client.listAssets("fail"));
        }
    }
}
