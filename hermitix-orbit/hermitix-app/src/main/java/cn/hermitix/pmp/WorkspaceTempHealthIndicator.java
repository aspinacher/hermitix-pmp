package cn.hermitix.pmp;

import cn.hermitix.pmp.platform.WorkspaceTemp;
import java.nio.file.Path;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

@Component("workspaceTemp")
public class WorkspaceTempHealthIndicator implements HealthIndicator {
    @Override
    public Health health() {
        try {
            Path root = WorkspaceTemp.verifyConfigured(System.getenv());
            return Health.up()
                    .withDetail("temporaryDirectory", root.toString())
                    .withDetail("effectiveTemp", System.getProperty("java.io.tmpdir"))
                    .build();
        } catch (IllegalStateException exception) {
            return Health.down(exception).build();
        }
    }
}
