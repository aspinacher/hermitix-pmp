package cn.hermitix.pmp;

import org.springframework.http.ResponseEntity;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * OpenAPI 导出（QA-27 切片；FR-M05「导出与运行时一致的 OpenAPI」）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>**导出不漂移**：从 Spring 运行时 {@link RequestMappingHandlerMapping} 反查路由
       生成——**与运行时一致**（同一真源），禁手写第二份路由清单漂移；</li>
 *   <li>导出含方法级信息（GET/POST＋路径——最小可用描述）。</li>
 * </ul>
 */
@RestController
public class OpenApiController {
    private final RequestMappingHandlerMapping handlerMapping;
    private final AuthController authController;
  /** M02 授权判定（FR-M02 接口侧）。 */
  private final AccessController accessController;

    public OpenApiController(
            @org.springframework.beans.factory.annotation.Qualifier("requestMappingHandlerMapping")
            RequestMappingHandlerMapping handlerMapping,
            AuthController authController,
    AccessController accessController) {
        this.handlerMapping = handlerMapping;
        this.authController = authController;
    this.accessController = accessController;
    }

    /**
     * 导出 OpenAPI 路径清单（运行时反查——导出不漂移）。
     */
    /**
     * 解析会话用户（其余控制器同款辅助；无会话返回 null）。
     */
    private String user(String header) {
        return authController.currentUser(header);
    }

    /**
     * 功能权限判定（FR-M02 接口侧＋开放API 导出：导出需 openapi:export）。
     */
    private ResponseEntity<Map<String, Object>> forbiddenIfNoPermission(String user) {
        if (accessController.decide(user, "openapi:export").allowed()) {
            return null;
        }
        return ResponseEntity.status(403)
                .body(Map.of("message", "无权限执行该操作"));
    }

    @GetMapping("/api/v1/openapi")
    public ResponseEntity<Map<String, Object>> export(
            @org.springframework.web.bind.annotation.RequestHeader(value = "Authorization",
                    required = false) String header) {
        String user = user(header);
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("message", "会话无效或已过期"));
        }
        // 功能权限判定（FR-M02 接口侧＋开放API 导出：导出需 openapi:export）
        ResponseEntity<Map<String, Object>> forbidden = forbiddenIfNoPermission(user);
        if (forbidden != null) {
            return forbidden;
        }
        Map<String, String> paths = new TreeMap<>();  // 排序输出稳定
        for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : handlerMapping
                .getHandlerMethods().entrySet()) {
            RequestMappingInfo info = entry.getKey();
            var patterns = info.getPatternValues();
            if (patterns.isEmpty()) {
                continue;
            }
            String path = patterns.iterator().next();
            String methods = info.getMethodsCondition().getMethods().isEmpty() ? "ANY"
                    : info.getMethodsCondition().getMethods().iterator().next().name();
            paths.merge(path, methods, (a, b) -> a + "|" + b);
        }
        List<Map<String, Object>> items = paths.entrySet().stream()
                .map(e -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("path", e.getKey());
                    row.put("methods", e.getValue());
                    return row;
                }).toList();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("openapi", "3.0.3");
        body.put("title", "hermitix-pmp 运行时导出（与路由同源禁漂移）");
        body.put("items", items);
        body.put("total", items.size());
        return ResponseEntity.ok(body);
    }
}
