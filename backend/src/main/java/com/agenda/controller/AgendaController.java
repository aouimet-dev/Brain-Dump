package com.agenda.controller;

import com.agenda.dto.AgendaDashboardDto;
import com.agenda.dto.SignalAnalysisResult;
import com.agenda.dto.SignalLogDto;
import com.agenda.dto.SignalRequestDto;
import com.agenda.dto.SnoozeRequestDto;
import com.agenda.dto.TopicItemDto;
import com.agenda.dto.UpdateTopicRequestDto;
import com.agenda.service.AgendaDashboardService;
import com.agenda.service.DecisionEngineService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class AgendaController {

    private final DecisionEngineService decisionEngineService;
    private final AgendaDashboardService agendaDashboardService;

    @GetMapping("/dashboard")
    public ResponseEntity<AgendaDashboardDto> getDashboard() {
        return ResponseEntity.ok(agendaDashboardService.getDashboard());
    }

    @PostMapping("/signals")
    public ResponseEntity<Map<String, Object>> postSignal(@Valid @RequestBody SignalRequestDto request) {
        SignalAnalysisResult analysisResult = decisionEngineService.processSignal(request.getContent());
        AgendaDashboardDto dashboard = agendaDashboardService.getDashboard();
        return ResponseEntity.ok(Map.of(
                "analysis", analysisResult,
                "dashboard", dashboard
        ));
    }

    @GetMapping("/topics/{id}/signals")
    public ResponseEntity<List<SignalLogDto>> getTopicSignals(@PathVariable Long id) {
        return ResponseEntity.ok(agendaDashboardService.getSignalsForTopic(id));
    }

    @PatchMapping("/topics/{id}/done")
    public ResponseEntity<TopicItemDto> markDone(@PathVariable Long id) {
        return ResponseEntity.ok(agendaDashboardService.markTopicAsDone(id));
    }

    @PatchMapping("/topics/{id}/snooze")
    public ResponseEntity<TopicItemDto> snoozeTopic(
            @PathVariable Long id,
            @RequestBody(required = false) SnoozeRequestDto request) {
        SnoozeRequestDto req = (request != null) ? request : new SnoozeRequestDto();
        return ResponseEntity.ok(agendaDashboardService.snoozeTopic(id, req.getDays(), req.getHours(), req.getWakeUpAt()));
    }

    @PatchMapping("/topics/{id}")
    public ResponseEntity<TopicItemDto> updateTopic(
            @PathVariable Long id,
            @RequestBody UpdateTopicRequestDto request) {
        return ResponseEntity.ok(agendaDashboardService.updateTopic(id, request));
    }

    @DeleteMapping("/topics/{id}")
    public ResponseEntity<Void> deleteTopic(@PathVariable Long id) {
        agendaDashboardService.deleteTopic(id);
        return ResponseEntity.noContent().build();
    }
}
