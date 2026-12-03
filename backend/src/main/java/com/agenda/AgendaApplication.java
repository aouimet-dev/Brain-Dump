package com.agenda;

import com.agenda.desktop.DesktopLauncher;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

@SpringBootApplication
@ConfigurationPropertiesScan
public class AgendaApplication {

    public static void main(String[] args) throws IOException {
        // SQLite ne crée pas les dossiers parents.
        Files.createDirectories(Path.of(System.getProperty("user.home"), ".agenda-copilot"));
        if (DesktopLauncher.focusRunningInstance(args)) {
            return;
        }
        SpringApplication.run(AgendaApplication.class, args);
    }
}
