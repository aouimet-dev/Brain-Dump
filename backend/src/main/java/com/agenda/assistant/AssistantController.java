package com.agenda.assistant;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

@RestController
@RequestMapping("/api/assistant/messages")
class AssistantController {

    record SendRequest(@NotBlank @Size(max = 10_000) String content) { }

    record ClarifyRequest(int option) { }

    private final AssistantService assistant;
    private final AssistantStreamer streamer;

    AssistantController(AssistantService assistant, AssistantStreamer streamer) {
        this.assistant = assistant;
        this.streamer = streamer;
    }

    @GetMapping
    List<ChatMessageDto> history(@RequestParam(defaultValue = "50") int limit) {
        return assistant.history(Math.clamp(limit, 1, 200));
    }

    @PostMapping
    AssistantTurn send(@Valid @RequestBody SendRequest request) {
        return assistant.send(request.content());
    }

    /** Même traitement que {@code POST /messages}, en SSE : événements {@code step}, {@code thinking}, {@code token}, puis {@code done} ou {@code error}. */
    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE + ";charset=UTF-8")
    SseEmitter stream(@Valid @RequestBody SendRequest request) {
        return streamer.open(request.content());
    }

    @PostMapping("/{id}/clarify")
    AssistantTurn clarify(@PathVariable long id, @RequestBody ClarifyRequest request) {
        return assistant.clarify(id, request.option());
    }
}
