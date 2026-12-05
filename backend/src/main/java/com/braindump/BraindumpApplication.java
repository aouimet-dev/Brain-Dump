package com.braindump;

import com.braindump.config.AppPaths;
import com.braindump.desktop.DesktopLauncher;
import java.io.IOException;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class BraindumpApplication {

    public static void main(String[] args) throws IOException {
        AppPaths.init();
        if (DesktopLauncher.focusRunningInstance(args)) {
            return;
        }
        SpringApplication.run(BraindumpApplication.class, args);
    }
}
