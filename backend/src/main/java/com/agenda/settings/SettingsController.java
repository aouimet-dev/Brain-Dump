package com.agenda.settings;

import com.agenda.config.AppMode;
import com.agenda.llm.OllamaClient;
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
    private final OllamaClient ollama;

    SettingsController(SettingsService settings, OllamaClient ollama) {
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
    OllamaClient.Status llm() {
        return ollama.status();
    }

    @PutMapping("/llm/model")
    OllamaClient.Status selectModel(@RequestBody LlmModelDto request) {
        ollama.selectModel(request != null ? request.model() : null);
        return ollama.status();
    }

    @PutMapping("/llm")
    OllamaClient.Status updateLlm(@RequestBody LlmModelDto request) {
        ollama.selectModel(request != null ? request.model() : null);
        return ollama.status();
    }
}
