package com.agenda.controller;

import com.agenda.dto.ModeDto;
import com.agenda.service.SettingsService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/settings")
@RequiredArgsConstructor
public class SettingsController {

    private final SettingsService settingsService;

    @GetMapping("/mode")
    public ResponseEntity<ModeDto> getMode() {
        return ResponseEntity.ok(new ModeDto(settingsService.getMode()));
    }

    @PutMapping("/mode")
    public ResponseEntity<ModeDto> setMode(@Valid @RequestBody ModeDto request) {
        return ResponseEntity.ok(new ModeDto(settingsService.setMode(request.getMode())));
    }

    @PostMapping("/sandbox/reset")
    public ResponseEntity<Void> resetSandbox() {
        settingsService.resetSandbox();
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/sandbox/seed")
    public ResponseEntity<Void> seedDemoData() {
        settingsService.seedDemoData();
        return ResponseEntity.noContent().build();
    }
}
