package com.braindump;

import com.braindump.config.AppPaths;
import com.braindump.desktop.DesktopLauncher;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import java.io.IOException;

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
