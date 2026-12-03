package com.agenda.settings;

import com.agenda.config.AppMode;
import com.agenda.llm.LlmGateway;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/settings")
class SettingsController {

    record ModeDto(@NotNull AppMode mode) { }
    record LlmModelDto(String model) { }

    private final SettingsService settings;
    private final LlmGateway ollama;

    SettingsController(SettingsService settings, LlmGateway ollama) {
        this.settings = settings;
        this.ollama = ollama;
    }

    @GetMapping("/mode")
    ModeDto mode() {
        return new ModeDto(settings.mode());
    }

    @PutMapping("/mode")
    ModeDto switchMode(@Valid @RequestBody ModeDto request) {
        return new ModeDto(settings.switchTo(request.mode()));
    }

    @PostMapping("/sandbox/reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void resetSandbox() {
        settings.resetSandbox();
    }

    @PostMapping("/sandbox/seed")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void seedDemoData() {
        settings.seedDemoData();
    }

    @GetMapping("/llm")
    LlmGateway.Status llm() {
        return ollama.status();
    }

    @PutMapping("/llm/model")
    LlmGateway.Status selectModel(@RequestBody LlmModelDto request) {
        ollama.selectModel(request != null ? request.model() : null);
        return ollama.status();
    }

    @PutMapping("/llm")
    LlmGateway.Status updateLlm(@RequestBody LlmModelDto request) {
        ollama.selectModel(request != null ? request.model() : null);
        return ollama.status();
    }
}
