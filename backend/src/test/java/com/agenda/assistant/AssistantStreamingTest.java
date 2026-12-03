package com.agenda.assistant;

import com.agenda.assistant.Extraction.Mention;
import com.agenda.llm.LlmGateway;
import com.agenda.llm.LlmGateway.Chunk;
import com.agenda.llm.LlmUnavailableException;
import com.agenda.topic.Topic;
import com.agenda.topic.TopicRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** La passe 3 et les événements de progression : ordre des événements, thinking, erreurs, hors-ligne, déconnexion. */
@SpringBootTest
class AssistantStreamingTest {

    @Autowired AssistantService assistant;
    @Autowired TopicRepository topics;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean LlmGateway ollama;

    @BeforeEach
    void cleanDatabase() {
        jdbc.update("delete from chat_messages");
        jdbc.update("delete from signal_logs");
        jdbc.update("delete from topic_items");
    }

    private void pass1Returns(Mention... mentions) {
        when(ollama.chat(any(), any(), eq(Extraction.class))).thenReturn(new Extraction(false, List.of(mentions)));
    }

    private static List<String> names(List<AssistantEvent> events) {
        return events.stream().map(AssistantEvent::name).toList();
    }

    /** Les textes des événements d'un type, mis bout à bout (les étapes sont séparées par « | »). */
    private static String joined(List<AssistantEvent> events, Class<? extends AssistantEvent> type) {
        var sb = new StringBuilder();
        for (var e : events) {
            if (!type.isInstance(e)) continue;
            sb.append(switch (e) {
                case AssistantEvent.Token t -> t.text();
                case AssistantEvent.Thinking t -> t.text();
                case AssistantEvent.Step s -> s.text() + "|";
                default -> "";
            });
        }
        return sb.toString();
    }

    private AssistantTurn stream(String message, List<AssistantEvent> events) {
        return assistant.stream(message, events::add);
    }

    // ── Ordre des événements ──────────────────────────────────────────────────

    @Test
    void streamsStepsThenThinkingThenTokensAndPersistsOnlyTheFinalAnswer() {
        pass1Returns(new Mention("Zeta", "Lancer Zeta", null, null));
        when(ollama.stream(any())).thenReturn(Flux.just(
                Chunk.thought("Je réfléchis"), Chunk.thought(" un peu."),
                Chunk.text("\n\n"), Chunk.text("C'est noté, "), Chunk.text("Zeta est créé.")));
        var events = new ArrayList<AssistantEvent>();

        var turn = stream("Je commence Zeta", events);

        assertThat(names(events)).containsExactly(
                "step", "step", "step", "step",       // cherche, analyse, applique, rédige
                "thinking", "thinking", "token", "token");
        assertThat(joined(events, AssistantEvent.Step.class)).isEqualTo(
                "Je cherche les projets dont tu parles…|Analyse de « Zeta »…|J'applique les changements…|Je rédige la réponse…|");
        assertThat(joined(events, AssistantEvent.Thinking.class)).isEqualTo("Je réfléchis un peu.");
        assertThat(joined(events, AssistantEvent.Token.class)).isEqualTo("C'est noté, Zeta est créé.");

        // Le message persisté est la réponse complète, sans la réflexion ; les changements sont ceux réellement appliqués.
        var reply = turn.messages().getLast();
        assertThat(reply.content()).isEqualTo("C'est noté, Zeta est créé.");
        assertThat(reply.changes()).singleElement().satisfies(c -> assertThat(c.kind()).isEqualTo(Change.Kind.CREATED));
        assertThat(assistant.history(10)).extracting(ChatMessageDto::content)
                .containsExactly("Je commence Zeta", "C'est noté, Zeta est créé.");
        assertThat(topics.findAll()).extracting(Topic::getTitle).containsExactly("Zeta");
    }

    @Test
    void thePassThreePromptListsTheChangesReallyApplied() {
        pass1Returns(new Mention("Zeta", "Lancer Zeta", null, null));
        when(ollama.stream(any())).thenReturn(Flux.just(Chunk.text("ok")));

        stream("Je commence Zeta", new ArrayList<>());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<LlmGateway.Message>> prompt = ArgumentCaptor.forClass(List.class);
        verify(ollama).stream(prompt.capture());
        var system = prompt.getValue().get(1).content();
        assertThat(system).contains("CHANGEMENTS APPLIQUÉS").contains("Zeta : CREATED");
        assertThat(prompt.getValue().getLast().content()).isEqualTo("Je commence Zeta");
    }

    @Test
    void worksWithoutThinkingWhenTheModelDoesNotThink() {
        pass1Returns(new Mention("Zeta", "Lancer Zeta", null, null));
        when(ollama.stream(any())).thenReturn(Flux.just(Chunk.text("Bonjour "), Chunk.text("toi")));
        var events = new ArrayList<AssistantEvent>();

        var turn = stream("Je commence Zeta", events);

        assertThat(names(events)).containsExactly("step", "step", "step", "step", "token", "token");
        assertThat(turn.messages().getLast().content()).isEqualTo("Bonjour toi");
    }

    @Test
    void aQuestionIsAnsweredByTheModelAndChangesNothing() {
        when(ollama.chat(any(), any(), eq(Extraction.class))).thenReturn(new Extraction(true, List.of()));
        when(ollama.chat(any(), any(), eq(Interpretation.class))).thenReturn(new Interpretation("brouillon", List.of()));
        when(ollama.stream(any())).thenReturn(Flux.just(Chunk.text("Rien de prévu.")));
        var events = new ArrayList<AssistantEvent>();

        var turn = stream("Je fais quoi ?", events);

        assertThat(names(events)).containsExactly("step", "step", "token");
        assertThat(turn.messages().getLast().content()).isEqualTo("Rien de prévu.");
        assertThat(turn.messages().getLast().changes()).isEmpty();
        assertThat(topics.count()).isZero();
    }

    @Test
    void theNonStreamedSendNeverCallsTheStreamingModel() {
        pass1Returns(new Mention("Zeta", "Lancer Zeta", null, null));

        var turn = assistant.send("Je commence Zeta");

        assertThat(turn.messages().getLast().content()).isEqualTo("C'est noté.");
        verify(ollama, never()).stream(any());
    }

    // ── Question du code : pas de LLM ─────────────────────────────────────────

    @Test
    void aClarificationQuestionStaysTheCodesTextWithoutCallingTheModel() {
        topics.save(new Topic("BIG data"));
        topics.save(new Topic("BIG infra"));
        pass1Returns(new Mention("big", "relancer CSI", null, null));
        var events = new ArrayList<AssistantEvent>();

        var turn = stream("faut relancer CSI pour big", events);

        var question = turn.messages().getLast();
        assertThat(question.content()).contains("« big »");
        assertThat(question.options()).isNotEmpty();
        assertThat(joined(events, AssistantEvent.Token.class)).isEqualTo(question.content());
        assertThat(names(events)).doesNotContain("thinking");
        verify(ollama, never()).stream(any());
    }

    @Test
    void aTypedAnswerToAQuestionIsEmittedAsOneTokenWithoutPassThree() {
        topics.save(new Topic("BIG data"));
        topics.save(new Topic("BIG infra"));
        pass1Returns(new Mention("big", "relancer CSI", null, null));
        stream("faut relancer CSI pour big", new ArrayList<>());
        var events = new ArrayList<AssistantEvent>();

        var turn = stream("BIG data", events);

        assertThat(turn.messages().getLast().content()).contains("BIG data");
        assertThat(joined(events, AssistantEvent.Token.class)).isEqualTo(turn.messages().getLast().content());
        verify(ollama, never()).stream(any());
    }

    // ── Erreurs ───────────────────────────────────────────────────────────────

    @Test
    void whenTheModelFailsBeforeAnyTokenTheCodesTextIsEmittedAndPersisted() {
        pass1Returns(new Mention("Zeta", "Lancer Zeta", null, null));
        when(ollama.stream(any())).thenReturn(Flux.error(new LlmUnavailableException("Ollama indisponible : boom", null)));
        var events = new ArrayList<AssistantEvent>();

        var turn = stream("Je commence Zeta", events);

        assertThat(turn.messages().getLast().content()).isEqualTo("C'est noté.");
        assertThat(joined(events, AssistantEvent.Token.class)).isEqualTo("C'est noté.");
        assertThat(topics.findAll()).extracting(Topic::getTitle).containsExactly("Zeta"); // les changements restent
    }

    @Test
    void whenTheModelFailsMidStreamThePartialTextIsReplacedByTheCodesTextInTheFinalMessage() {
        pass1Returns(new Mention("Zeta", "Lancer Zeta", null, null));
        when(ollama.stream(any())).thenReturn(Flux.concat(Flux.just(Chunk.text("Début de ré")),
                Flux.error(new LlmUnavailableException("coupé", null))));
        var events = new ArrayList<AssistantEvent>();

        var turn = stream("Je commence Zeta", events);

        assertThat(joined(events, AssistantEvent.Token.class)).isEqualTo("Début de ré"); // rien d'ajouté au partiel
        assertThat(turn.messages().getLast().content()).isEqualTo("C'est noté."); // `done` fait foi
        assertThat(assistant.history(10).getLast().content()).isEqualTo("C'est noté.");
    }

    @Test
    void anEmptyAnswerFromTheModelFallsBackToTheCodesText() {
        pass1Returns(new Mention("Zeta", "Lancer Zeta", null, null));
        when(ollama.stream(any())).thenReturn(Flux.just(Chunk.thought("hmm"), Chunk.text("  \n")));
        var events = new ArrayList<AssistantEvent>();

        var turn = stream("Je commence Zeta", events);

        assertThat(turn.messages().getLast().content()).isEqualTo("C'est noté.");
        assertThat(joined(events, AssistantEvent.Token.class)).isEqualTo("C'est noté.");
    }

    @Test
    void anUnconfiguredStreamingModelNeverBreaksTheTurn() {
        pass1Returns(new Mention("Zeta", "Lancer Zeta", null, null));
        // ollama.stream(...) retourne null (simulé) : repli sur le texte du code.

        var turn = stream("Je commence Zeta", new ArrayList<>());

        assertThat(turn.messages().getLast().content()).isEqualTo("C'est noté.");
    }

    // ── Hors-ligne ────────────────────────────────────────────────────────────

    @Test
    void withoutOllamaTheOfflineInterpreterAnswersThroughTheSameStream() {
        when(ollama.chat(any(), any(), eq(Extraction.class))).thenThrow(new LlmUnavailableException("down", null));
        var events = new ArrayList<AssistantEvent>();

        var turn = stream("ABR - relire la PR\nBIG : pas de dispo de CSI", events);

        assertThat(joined(events, AssistantEvent.Step.class)).contains("mode hors-ligne");
        assertThat(names(events)).doesNotContain("thinking");
        assertThat(turn.messages().getLast().content()).isEqualTo(OfflineInterpreter.REPLY);
        assertThat(joined(events, AssistantEvent.Token.class)).isEqualTo(OfflineInterpreter.REPLY);
        assertThat(topics.findAll()).extracting(Topic::getTitle).containsExactlyInAnyOrder("ABR", "BIG");
        verify(ollama, never()).stream(any()); // Ollama vient de répondre « indisponible » : on ne le rappelle pas
    }

    // ── Déconnexion du client ─────────────────────────────────────────────────

    @Test
    void aClientGoneBeforeChangesAbortsWithoutApplyingAnything() {
        pass1Returns(new Mention("Zeta", "Lancer Zeta", null, null));
        Consumer<AssistantEvent> gone = e -> {
            if (e instanceof AssistantEvent.Step s && s.text().startsWith("Analyse")) throw new StreamAbortedException("parti");
        };

        assertThatThrownBy(() -> assistant.stream("Je commence Zeta", gone)).isInstanceOf(StreamAbortedException.class);

        assertThat(topics.count()).isZero();
        verify(ollama, never()).stream(any());
    }

    @Test
    void aClientGoneDuringTheAnswerStillLeavesAConsistentConversation() {
        pass1Returns(new Mention("Zeta", "Lancer Zeta", null, null));
        when(ollama.stream(any())).thenReturn(Flux.just(Chunk.text("Bon"), Chunk.text("jour")));
        Consumer<AssistantEvent> gone = e -> {
            if (e instanceof AssistantEvent.Token) throw new StreamAbortedException("parti");
        };

        assertThatThrownBy(() -> assistant.stream("Je commence Zeta", gone)).isInstanceOf(StreamAbortedException.class);

        // Les changements sont appliqués : le message assistant existe, avec le texte du code (jamais un texte partiel).
        assertThat(topics.findAll()).extracting(Topic::getTitle).containsExactly("Zeta");
        assertThat(assistant.history(10)).extracting(ChatMessageDto::content).containsExactly("Je commence Zeta", "C'est noté.");
    }
}
