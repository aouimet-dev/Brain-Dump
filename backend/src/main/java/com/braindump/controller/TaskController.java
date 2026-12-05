package com.braindump.controller;

import com.braindump.dto.Dashboard;
import com.braindump.model.Task;
import com.braindump.service.TaskService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
class TaskController {

    record SnoozeRequest(Integer days) {}

    private final TaskService tasks;

    TaskController(TaskService tasks) {
        this.tasks = tasks;
    }

    @GetMapping("/dashboard")
    Dashboard dashboard() {
        return tasks.dashboard();
    }

    @PatchMapping("/tasks/{id}/done")
    Task done(@PathVariable long id) {
        return tasks.complete(id);
    }

    @PatchMapping("/tasks/{id}/snooze")
    Task snooze(@PathVariable long id, @RequestBody(required = false) SnoozeRequest request) {
        var days = request == null || request.days() == null ? 1 : request.days();
        return tasks.snooze(id, days);
    }

    @PatchMapping("/tasks/{id}/reopen")
    Task reopen(@PathVariable long id) {
        return tasks.reopen(id);
    }

    @PatchMapping("/tasks/{id}")
    Task update(@PathVariable long id, @RequestBody TaskService.Patch patch) {
        return tasks.update(id, patch);
    }

    @DeleteMapping("/tasks/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable long id) {
        tasks.delete(id);
    }
}
