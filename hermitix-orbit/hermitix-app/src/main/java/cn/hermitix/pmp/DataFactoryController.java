package cn.hermitix.pmp;

import cn.hermitix.pmp.testing.DataFactoryService;
import cn.hermitix.pmp.testing.DataFactoryService.Claim;
import cn.hermitix.pmp.testing.DataFactoryService.DataRow;
import cn.hermitix.pmp.testing.DataFactoryService.DslScript;
import cn.hermitix.pmp.testing.DataFactoryService.RejectedException;
import cn.hermitix.pmp.testing.DataFactoryService.Repository;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 造数 API（QA-05 切片；契约与 FR-M12 对齐：脚本/池/租约/数据行来源追溯）。
 *
 * <ul>
 *   <li>POST /api/v1/testing/scripts —— 登记脚本（三端共享单一定义）；</li>
 *   <li>POST /api/v1/testing/pools/{pool}/entries —— 池条目录入；</li>
 *   <li>POST /api/v1/testing/pools/{pool}/claims/{key} —— 领取租约；
 *       POST /claims/{id}/release 释放；</li>
 *   <li>POST /api/v1/testing/data-rows —— 生成数据行（锚定脚本＋租约）；</li>
 *   <li>GET  /api/v1/testing/data-rows —— 数据行列表（来源追溯）。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/testing")
public class DataFactoryController {
    private final InMemoryDataRepository repository = new InMemoryDataRepository();
    private final DataFactoryService service;
    private final AuthController authController;
    /** M02 授权判定（FR-M02 接口侧＋FR-M12 造数「数据行可追脚本与取用记录」）。 */
    private final AccessController accessController;

    public DataFactoryController(AuthController authController, AccessController accessController,
            org.springframework.beans.factory.ObjectProvider<DataFactoryService.Repository> jpaRepo) {
        this.authController = authController;
        this.accessController = accessController;
        // Q1 模式：jpa 开关注入持久化仓，缺省 memory（fallback 自持内存仓）
        DataFactoryService.Repository jpa = jpaRepo.getIfAvailable();
        DataFactoryService.Repository effective = jpa != null ? jpa : repository;
        this.service = new DataFactoryService(effective);
    }

    static final class InMemoryDataRepository implements Repository {
        private final Map<String, DslScript> scripts = new LinkedHashMap<>();
        private final Map<String, List<DataFactoryService.PoolEntry>> pools = new LinkedHashMap<>();
        private final Map<String, List<Claim>> claims = new LinkedHashMap<>();
        private final List<DataRow> rows = new java.util.ArrayList<>();

        @Override
        public Optional<DslScript> findScript(String code) {
            return Optional.ofNullable(scripts.get(code));
        }

        @Override
        public void putScript(DslScript script) {
            scripts.put(script.code(), script);
        }

        @Override
        public List<DataFactoryService.PoolEntry> pool(String poolCode) {
            return List.copyOf(pools.getOrDefault(poolCode, List.of()));
        }

        @Override
        public void putEntry(DataFactoryService.PoolEntry entry) {
            List<DataFactoryService.PoolEntry> list = pools.computeIfAbsent(
                    entry.poolCode(), k -> new java.util.ArrayList<>());
            list.removeIf(e -> e.key().equals(entry.key()));
            list.add(entry);
        }

        @Override
        public List<Claim> claims(String poolCode) {
            return List.copyOf(claims.getOrDefault(poolCode, List.of()));
        }

        @Override
        public Optional<Claim> findClaim(String claimId) {
            Optional<Claim> latest = Optional.empty();
            for (List<Claim> list : claims.values()) {
                for (Claim c : list) {
                    if (c.id().equals(claimId)) latest = Optional.of(c);
                }
            }
            return latest;
        }

        @Override
        public void putClaim(Claim claim) {
            claims.computeIfAbsent(claim.poolCode(), k -> new java.util.ArrayList<>()).add(claim);
        }

        @Override
        public List<DataRow> dataRows() {
            return List.copyOf(rows);
        }

        @Override
        public void putDataRow(DataRow row) {
            rows.add(row);
        }
    }

    public record CreateScriptRequest(String code, String name, String dsl) {
    }

    public record EntryRequest(String key, String value) {
    }

    public record ClaimRequest(String claimant) {
    }

    public record DataRowRequest(String id, String scriptCode, String claimId,
            String payload) {
    }

    private String user(String header) {
        return authController.currentUser(header);
    }

    /**
     * 功能权限判定（FR-M02 接口侧）。
     *
     * <p>口径（FR-M12 造数「数据行可追脚本与取用记录」）：查看数据行与取值池需 {@code datafactory:read}；
     * 登记脚本／池条目／领取与释放租约／数据行登记需 {@code datafactory:write}（写入均留痕）。
     * 无权限统一 403＋统一文案。
     */
    private ResponseEntity<?> forbiddenIfNoPermission(String user, String permissionCode) {
        if (accessController.decide(user, permissionCode).allowed()) {
            return null;
        }
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(Map.of("message", "无权限执行该操作"));
    }

    private ResponseEntity<?> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("message", "会话无效或已过期"));
    }

    private ResponseEntity<?> conflict(RejectedException failure) {
        String message = switch (failure.reason()) {
            case KEY_ALREADY_CLAIMED -> "该取值已被领取（租约未释放）";
            case CLAIM_ALREADY_RELEASED -> "租约已释放，禁止重复释放";
            case DUPLICATE -> "对象已存在";
            case NOT_FOUND -> "对象不存在";
            case EXHAUSTED -> "取值池已耗尽";
        };
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", message));
    }

    @PostMapping("/scripts")
    public ResponseEntity<?> script(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody CreateScriptRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M12 造数「数据行可追脚本与取用记录」）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "datafactory:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            DslScript s = service.createScript(request.code(), request.name(),
                    request.dsl(), user);
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("code", s.code()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/pools/{pool}/entries")
    public ResponseEntity<?> entry(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("pool") String pool, @RequestBody EntryRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M12 造数「数据行可追脚本与取用记录」）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "datafactory:write");
        if (forbidden != null) {
            return forbidden;
        }
        service.addPoolEntry(pool, request.key(), request.value());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(Map.of("pool", pool, "key", request.key()));
    }

    @PostMapping("/pools/{pool}/claims/{key}")
    public ResponseEntity<?> claim(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("pool") String pool, @PathVariable("key") String key,
            @RequestBody(required = false) ClaimRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M12 造数「数据行可追脚本与取用记录」）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "datafactory:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            Claim c = service.claim(pool, key,
                    request == null ? user : request.claimant());
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("id", c.id(), "released", c.released()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/claims/{id}/release")
    public ResponseEntity<?> release(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("id") String id) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M12 造数「数据行可追脚本与取用记录」）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "datafactory:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            Claim c = service.release(id);
            return ResponseEntity.ok(Map.of("id", c.id(), "released", c.released()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/data-rows")
    public ResponseEntity<?> dataRow(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody DataRowRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M12 造数「数据行可追脚本与取用记录」）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "datafactory:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            DataRow r = service.generateData(request.id(), request.scriptCode(),
                    request.claimId(), request.payload());
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "id", r.id(), "scriptCode", r.scriptCode(), "claimId", r.claimId()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @GetMapping("/data-rows")
    public ResponseEntity<?> dataRows(@RequestHeader(value = "Authorization", required = false) String header) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M12 造数「数据行可追脚本与取用记录」）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "datafactory:read");
        if (forbidden != null) {
            return forbidden;
        }
        List<Map<String, Object>> items = service.dataRows().stream().map(r -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", r.id());
            row.put("scriptCode", r.scriptCode());
            row.put("claimId", r.claimId());
            return row;
        }).toList();
        return ResponseEntity.ok(Map.of("items", items, "total", items.size()));
    }
}
