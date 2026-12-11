package com.yunchi.rc;

import com.yunchi.rc.auth.PublicPaths;
import io.swagger.v3.parser.OpenAPIV3Parser;
import io.swagger.v3.parser.core.models.ParseOptions;
import io.swagger.v3.parser.core.models.SwaggerParseResult;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class OpenApiContractTest {
    private static final Path SRS = Path.of("..", "..", "docs", "云驰租车-开发需求规格说明书-v2.1.md");
    private static final Path CONTRACT = Path.of("..", "..", "docs", "contracts", "openapi.yaml");
    private static final Pattern SRS_ROW = Pattern.compile("^\\|[^|]+\\|\\s*([^|]+)\\s*\\|\\s*`([^`]+)`\\s*\\|.*$");
    private static final Set<String> METHODS = Set.of("get", "post", "put", "delete", "patch", "options", "head", "trace");

    @Test
    void contractCoversEverySrsPathAndMethodWithValidOperationMetadata() throws Exception {
        String srs = Files.readString(SRS);
        String contract = CONTRACT.toString();
        ParseOptions options = new ParseOptions();
        options.setResolve(true);
        SwaggerParseResult parsed = new OpenAPIV3Parser().readLocation(contract, null, options);

        assertNotNull(parsed.getOpenAPI(), () -> "OpenAPI parse failed: " + parsed.getMessages());
        assertTrue(parsed.getMessages() == null || parsed.getMessages().isEmpty(), () -> "OpenAPI validation errors: " + parsed.getMessages());
        assertNotNull(parsed.getOpenAPI().getPaths());

        Set<String> expected = readSrsOperations(srs);
        applyApprovedM1Operations(expected);
        Set<String> actual = new HashSet<>();
        Set<String> operationIds = new HashSet<>();
        parsed.getOpenAPI().getPaths().forEach((path, item) -> item.readOperationsMap().forEach((method, operation) -> {
            actual.add(method.name().toUpperCase(Locale.ROOT) + " " + path);
            assertNotNull(operation.getOperationId(), path + " " + method + " 缺少 operationId");
            assertFalse(operation.getOperationId().isBlank(), path + " " + method + " 的 operationId 为空");
            assertTrue(operationIds.add(operation.getOperationId()), "operationId 重复: " + operation.getOperationId());
            assertNotNull(operation.getResponses(), path + " " + method + " 缺少 responses");
            assertFalse(operation.getResponses().isEmpty(), path + " " + method + " 的 responses 为空");
            String status = operation.getExtensions() == null
                    ? null : (String) operation.getExtensions().get("x-contract-status");
            assertTrue(Set.of("pending-schema", "partial-schema", "frozen").contains(status), path + " " + method + " 的契约状态无效: " + status);
        }));

        assertEquals(expected, actual, () -> "SRS 与 OpenAPI 操作不一致；缺失=" + difference(expected, actual) + "；多余=" + difference(actual, expected));
    }

    @Test
    void securityFreeOperationsMatchJwtPublicPathWhitelist() {
        ParseOptions options = new ParseOptions();
        options.setResolve(true);
        SwaggerParseResult parsed = new OpenAPIV3Parser()
                .readLocation(CONTRACT.toString(), null, options);

        assertNotNull(parsed.getOpenAPI(), () -> "OpenAPI parse failed: " + parsed.getMessages());
        parsed.getOpenAPI().getPaths().forEach((path, item) ->
                item.readOperationsMap().forEach((method, operation) -> {
                    String concretePath = path.replaceAll("\\{[^/]+}", "1");
                    boolean explicitlyPublic = operation.getSecurity() != null
                            && operation.getSecurity().isEmpty();
                    assertEquals(explicitlyPublic,
                            PublicPaths.isPublic(method.name(), concretePath),
                            () -> method + " " + path + " 的 security: [] 与 JWT 白名单不一致");
                }));
    }

    private Set<String> readSrsOperations(String srs) {
        Set<String> operations = new HashSet<>();
        boolean inApiTable = false;
        for (String line : srs.split("\\R")) {
            if (line.startsWith("### 9.2 ")) {
                inApiTable = true;
                continue;
            }
            if (inApiTable && line.startsWith("### ")) break;
            if (!inApiTable) continue;
            Matcher row = SRS_ROW.matcher(line);
            if (!row.matches()) continue;
            String methods = row.group(1).trim();
            String path = row.group(2).trim();
            if (!path.startsWith("/api/")) continue;
            if (methods.equals("CRUD")) methods = "GET/POST/PUT/DELETE";
            for (String method : methods.split("/")) operations.add(method.trim().toUpperCase(Locale.ROOT) + " " + path);
        }
        return operations;
    }

    private void applyApprovedM1Operations(Set<String> operations) {
        // M1 admin API and auth runtime contracts refine the SRS operation list.
        operations.removeAll(Set.of(
                "PUT /api/admin/employees", "DELETE /api/admin/employees",
                "PUT /api/admin/roles", "DELETE /api/admin/roles"));
        operations.addAll(Set.of(
                "GET /api/admin/employees/{id}", "PUT /api/admin/employees/{id}",
                "DELETE /api/admin/employees/{id}", "GET /api/admin/roles/{id}",
                "PUT /api/admin/roles/{id}", "DELETE /api/admin/roles/{id}",
                "POST /api/user/auth/refresh", "POST /api/user/auth/logout",
                "POST /api/store/auth/refresh", "POST /api/store/auth/logout",
                "POST /api/admin/auth/refresh", "POST /api/admin/auth/logout",
                "PUT /api/store/auth/password", "PUT /api/admin/auth/password"));
    }

    private Set<String> difference(Set<String> left, Set<String> right) {
        Set<String> result = new HashSet<>(left);
        result.removeAll(right);
        return result;
    }
}
