package com.agenda.web;

import com.agenda.planning.DashboardDto;
import com.agenda.planning.DashboardService;
import com.agenda.topic.NoteDto;
import com.agenda.topic.TopicDto;
import com.agenda.topic.TopicPatch;
import com.agenda.topic.TopicService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api")
class AgendaController {

    record SnoozeRequest(Integer days) { }

    private final DashboardService dashboard;
    private final TopicService topics;

    AgendaController(DashboardService dashboard, TopicService topics) {
        this.dashboard = dashboard;
        this.topics = topics;
    }

    @GetMapping("/dashboard")
    DashboardDto dashboard() {
        return dashboard.dashboard();
    }

    @GetMapping("/topics/{id}/notes")
    List<NoteDto> notes(@PathVariable long id) {
        return topics.notes(id);
    }

    @PatchMapping("/topics/{id}/done")
    TopicDto done(@PathVariable long id) {
        return topics.complete(id);
    }

    @PatchMapping("/topics/{id}/snooze")
    TopicDto snooze(@PathVariable long id, @RequestBody(required = false) SnoozeRequest request) {
        return topics.snooze(id, request == null || request.days() == null ? 1 : request.days());
    }

    @PatchMapping("/topics/{id}")
    TopicDto update(@PathVariable long id, @RequestBody TopicPatch patch) {
        return topics.update(id, patch);
    }

    @DeleteMapping("/topics/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable long id) {
        topics.delete(id);
    }
}
