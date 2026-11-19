package com.bb_docs.hermitix.mock.server.tcp.route;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 路由策略工厂。
 * 根据配置创建对应的路由策略。
 */
public class RouteStrategyFactory {

    /**
     * 根据策略名称和配置创建路由策略。
     *
     * @param strategyName 策略名称: cmdId, port, connection, composite
     * @param config       配置参数
     * @return 路由策略实例
     */
    public RouteStrategy createStrategy(String strategyName, Map<String, Object> config) {
        if (strategyName == null || strategyName.isBlank()) {
            strategyName = "cmdId"; // 默认策略
        }

        switch (strategyName.toLowerCase(Locale.ROOT)) {
            case "cmdid":
            case "cmd-id":
            case "message-type":
                return createCmdIdStrategy(config);

            case "port":
                return createPortStrategy(config);

            case "connection":
            case "session":
                return new ConnectionRouteStrategy();

            case "composite":
            case "chain":
                return createCompositeStrategy(config);

            default:
                throw new IllegalArgumentException("Unknown route strategy: " + strategyName);
        }
    }

    private RouteStrategy createCmdIdStrategy(Map<String, Object> config) {
        String cmdIdHeader = getString(config, "cmdIdHeader", "cmdId");
        String msgTypeHeader = getString(config, "msgTypeHeader", "msgType");
        return new CmdIdRouteStrategy(cmdIdHeader, msgTypeHeader);
    }

    private RouteStrategy createPortStrategy(Map<String, Object> config) {
        Map<Integer, String> portToGroup = new HashMap<>();
        Object portMapping = config.get("portMapping");
        if (portMapping instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<Object, Object> rawMap = (Map<Object, Object>) portMapping;
            for (Map.Entry<Object, Object> entry : rawMap.entrySet()) {
                try {
                    int port = Integer.parseInt(entry.getKey().toString());
                    portToGroup.put(port, entry.getValue().toString());
                } catch (NumberFormatException ignored) {}
            }
        }
        return new PortRouteStrategy(portToGroup);
    }

    private RouteStrategy createCompositeStrategy(Map<String, Object> config) {
        CompositeRouteStrategy composite = new CompositeRouteStrategy();
        Object strategiesConfig = config.get("strategies");
        if (strategiesConfig instanceof List) {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> strategies = (List<Map<String, Object>>) strategiesConfig;
            for (Map<String, Object> sConfig : strategies) {
                String name = getString(sConfig, "name", "cmdId");
                composite.addStrategy(createStrategy(name, sConfig));
            }
        } else {
            // 默认链：cmdId -> connection
            composite.addStrategy(createCmdIdStrategy(config));
            composite.addStrategy(new ConnectionRouteStrategy());
        }
        return composite;
    }

    private String getString(Map<String, Object> config, String key, String defaultValue) {
        Object val = config.get(key);
        return val != null ? val.toString() : defaultValue;
    }
}
