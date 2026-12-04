package com.braindump.controller;

import com.braindump.model.Dump;
import com.braindump.service.DumpService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api")
class DumpController {

    record DumpRequest(@NotBlank String content) { }

    private final DumpService dumps;

    DumpController(DumpService dumps) {
        this.dumps = dumps;
    }

    /** Retour immédiat : le dump est en file, le triage se fait en arrière-plan. */
    @PostMapping("/dumps")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Dump submit(@Valid @RequestBody DumpRequest request) {
        return dumps.submit(request.content());
    }

    @GetMapping("/dumps")
    List<Dump> recent(@RequestParam(defaultValue = "50") int limit) {
        return dumps.recent(Math.clamp(limit, 1, 200));
    }

    @PostMapping("/dumps/{id}/retry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Dump retry(@PathVariable long id) {
        return dumps.retry(id);
    }

    @PostMapping("/reflect")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void reflect() {
        dumps.reflectNow();
    }
}
