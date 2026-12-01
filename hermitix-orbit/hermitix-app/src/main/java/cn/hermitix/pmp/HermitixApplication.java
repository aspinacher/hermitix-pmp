package cn.hermitix.pmp;

import cn.hermitix.pmp.platform.WorkspaceTemp;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class HermitixApplication {
    public static void main(String[] args) {
        WorkspaceTemp.configureFromEnvironment();
        SpringApplication.run(HermitixApplication.class, args);
    }
}
