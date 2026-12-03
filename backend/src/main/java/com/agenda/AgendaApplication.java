package com.agenda;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class AgendaApplication {

    public static void main(String[] args) {
        ensureDataDirectoryExists();
        SpringApplication.run(AgendaApplication.class, args);
    }

    private static void ensureDataDirectoryExists() {
        String userHome = System.getProperty("user.home");
        if (userHome != null) {
            java.io.File dir = new java.io.File(userHome, ".agenda-copilot");
            if (!dir.exists()) {
                dir.mkdirs();
            }
        }
    }
}
