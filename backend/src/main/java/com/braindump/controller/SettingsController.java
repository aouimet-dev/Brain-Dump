package com.braindump.controller;

import com.braindump.config.DataSourceConfig.Mode;
import com.braindump.service.DumpService;
import com.braindump.service.LlmService;
import com.braindump.service.SettingsService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDateTime;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/settings")
class SettingsController {

    record ModeRequest(@NotNull Mode mode) {}

    record ModeDto(Mode mode, LocalDateTime testCopiedAt) {}

    record ModelRequest(String model) {}

    private final SettingsService settings;
    private final DumpService dumps;
    private final LlmService llm;

    SettingsController(SettingsService settings, DumpService dumps, LlmService llm) {
        this.settings = settings;
        this.dumps = dumps;
        this.llm = llm;
    }

    @GetMapping("/mode")
    ModeDto mode() {
        return new ModeDto(settings.mode(), settings.testCopiedAt());
    }

    /** Entrer en mode test copie la vraie base ; 409 si le pipeline travaille. */
    @PutMapping("/mode")
    ModeDto switchMode(@Valid @RequestBody ModeRequest request) {
        dumps.exclusive(() -> settings.switchTo(request.mode()));
        return mode();
    }

    @PostMapping("/test/reset")
    ModeDto resetTest() {
        dumps.exclusive(settings::resetTest);
        return mode();
    }

    @GetMapping("/llm")
    LlmService.Models llm() {
        return llm.models();
    }

    /** Impose un modèle pour un rôle ({@code triage} ou {@code reflection}) ; vide = choix automatique. */
    @PutMapping("/llm/{role}")
    LlmService.Models choose(@PathVariable String role, @RequestBody(required = false) ModelRequest request) {
        var model = request == null ? null : request.model();
        return llm.choose(LlmService.Role.valueOf(role.toUpperCase()), model);
    }
}
