package com.agenda.assistant;

import com.agenda.assistant.Interpretation.Action;
import com.agenda.llm.LlmUnavailableException;
import com.agenda.llm.OllamaClient;
import com.agenda.topic.NoteRepository;
import com.agenda.topic.Topic;
import com.agenda.topic.TopicRepository;
import com.agenda.topic.TopicState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Le parcours complet de l'agent, avec un LLM simulé et une vraie base SQLite de test. */
@SpringBootTest
class AssistantServiceTest {

    @Autowired AssistantService assistant;
    @Autowired TopicRepository topics;
    @Autowired NoteRepository notes;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean OllamaClient ollama;

    @BeforeEach
    void cleanDatabase() {
        jdbc.update("delete from chat_messages");
        jdbc.update("delete from signal_logs");
        jdbc.update("delete from topic_items");
    }

    private void llmUnderstands(String reply, Action... actions) {
        when(ollama.chat(any(), any(), eq(Interpretation.class))).thenReturn(new Interpretation(reply, List.of(actions)));
    }

    private static Action note(String project, Long topicId, String excerpt, String state, String waitingOn) {
        return new Action("NOTE", project, topicId, excerpt, state, waitingOn, null, null, null, null, null, null);
    }

    private Topic existing(String title) {
        return topics.save(new Topic(title));
    }

    @Test
    void unknownProjectIsCreatedAfterCheckingTheDatabase() {
        llmUnderstands("Nouveau projet Zeta noté.", note("Zeta", null, "Lancer Zeta", null, null));

        var turn = assistant.send("Je commence le projet Zeta");

        assertThat(topics.findAll()).extracting(Topic::getTitle).containsExactly("Zeta");
        var reply = turn.messages().getLast();
        assertThat(reply.content()).isEqualTo("Nouveau projet Zeta noté.");
        assertThat(reply.changes()).singleElement().satisfies(c -> assertThat(c.kind()).isEqualTo(Change.Kind.CREATED));
        assertThat(turn.dashboard().next().topic().title()).isEqualTo("Zeta");
    }

    @Test
    void existingProjectIsUpdatedNeverDuplicated() {
        var big = existing("BIG");
        // Le modèle se trompe d'id et de casse : la base fait foi.
        llmUnderstands("OK", note("big", 999L, "Pas de dispo de CSI", "WAITING_ON_OTHER", "CSI"));

        assistant.send("Pas de dispo de CSI pour les qualifs de BIG cette semaine");

        assertThat(topics.findAll()).singleElement().satisfies(t -> {
            assertThat(t.getId()).isEqualTo(big.getId());
            assertThat(t.getState()).isEqualTo(TopicState.WAITING_ON_OTHER);
            assertThat(t.getWaitingOn()).isEqualTo("CSI");
        });
        assertThat(notes.findByTopicIdOrderByCreatedAtDesc(big.getId()))
                .singleElement().satisfies(n -> assertThat(n.getRawContent()).isEqualTo("Pas de dispo de CSI"));
    }

    @Test
    void severalProjectsInOneMessageStayIsolated() {
        var abr = existing("ABR");
        llmUnderstands("Noté pour les deux.",
                note("ABR", abr.getId(), "PR à relire", null, null),
                note("KIT", null, "attendre Paul", "WAITING_ON_OTHER", "Paul"),
                note("ABR", abr.getId(), "doublon", null, null));

        var turn = assistant.send("ABR - PR à relire\nKIT - attendre Paul");

        assertThat(turn.messages().getLast().changes()).extracting(Change::title).containsExactly("ABR", "KIT");
        assertThat(topics.findById(abr.getId()).orElseThrow().getWaitingOn()).isNull();
        assertThat(notes.findByTopicIdOrderByCreatedAtDesc(abr.getId())).hasSize(1);
    }

    @Test
    void nicknameRecognisedByTheModelIsLearnedAsAlias() {
        var migration = existing("Migration Kube");
        llmUnderstands("OK", note("migration kube", migration.getId(), "c'est parti", null, null));
        assistant.send("on attaque la migration kube");

        llmUnderstands("OK", note("Migration Kubernetes", migration.getId(), "suite", null, null));
        assistant.send("la Migration Kubernetes avance");

        assertThat(topics.findById(migration.getId()).orElseThrow().aliases()).contains("Migration Kubernetes");
        assertThat(topics.count()).isEqualTo(1);
    }

    @Test
    void doubtfulProjectTriggersAQuestionThenTheAnswerIsAppliedAndRemembered() {
        var data = existing("BIG data");
        existing("BIG infra");
        llmUnderstands("OK", note("big", null, "relancer CSI", null, null));

        var question = assistant.send("faut relancer CSI pour big").messages().getLast();

        assertThat(question.content()).contains("« big »");
        assertThat(question.options()).extracting(Clarification.Option::label)
                .contains("BIG data", "BIG infra", "Nouveau projet « Big »");
        assertThat(notes.count()).isZero();

        var dataOption = question.options().stream().map(Clarification.Option::label).toList().indexOf("BIG data");
        var answer = assistant.clarify(question.id(), dataOption).messages().getLast();

        assertThat(answer.content()).contains("BIG data");
        assertThat(answer.options()).isEmpty();
        assertThat(notes.findByTopicIdOrderByCreatedAtDesc(data.getId())).hasSize(1);

        // Appris : « big » désigne désormais BIG data sans question.
        llmUnderstands("OK", note("big", null, "c'est réglé", null, null));
        assertThat(assistant.send("big avance").messages().getLast().options()).isEmpty();
        assertThat(notes.findByTopicIdOrderByCreatedAtDesc(data.getId())).hasSize(2);
    }

    @Test
    void typedAnswerToAQuestionIsUnderstoodWithoutTheModel() {
        existing("BIG data");
        var infra = existing("BIG infra");
        llmUnderstands("OK", note("big", null, "relancer CSI", null, null));
        assistant.send("faut relancer CSI pour big");

        var turn = assistant.send("big infra");

        verify(ollama, org.mockito.Mockito.times(1)).chat(any(), any(), eq(Interpretation.class));
        assertThat(turn.messages().getLast().content()).contains("BIG infra");
        assertThat(notes.findByTopicIdOrderByCreatedAtDesc(infra.getId())).hasSize(1);
    }

    @Test
    void choosingNewProjectCreatesIt() {
        existing("BIG");
        llmUnderstands("OK", note("Zeta", 1L, "démarrer", null, null));
        // Le modèle prétend que « Zeta » est BIG : on demande plutôt que de corrompre BIG.
        var question = assistant.send("démarrer Zeta").messages().getLast();
        assertThat(question.options()).isNotEmpty();

        assistant.clarify(question.id(), question.options().size() - 1);

        assertThat(topics.findAll()).extracting(Topic::getTitle).containsExactlyInAnyOrder("BIG", "Zeta");
    }

    @Test
    void completingAnAlreadyDoneProjectIsIgnored() {
        var budget = existing("Budget");
        budget.setState(TopicState.DONE);
        topics.save(budget);
        llmUnderstands("OK", new Action("COMPLETE", "Budget", budget.getId(), "réglé", null, null, null, null, null, null, null, null));

        assertThat(assistant.send("le budget est réglé").messages().getLast().changes()).isEmpty();
        assertThat(notes.count()).isZero();
    }

    @Test
    void questionsDoNotChangeAnything() {
        existing("BIG");
        llmUnderstands("Commence par BIG.");

        var turn = assistant.send("je fais quoi maintenant ?");

        assertThat(turn.messages().getLast().content()).isEqualTo("Commence par BIG.");
        assertThat(turn.messages().getLast().changes()).isEmpty();
        assertThat(notes.count()).isZero();
    }

    @Test
    void withoutOllamaTheAgentStillUnderstandsHeadersAndKnownNames() {
        var big = existing("BIG");
        when(ollama.chat(any(), any(), eq(Interpretation.class)))
                .thenThrow(new LlmUnavailableException("down", null));

        var turn = assistant.send("ABR - relire la PR\nBIG : pas de dispo de CSI");

        assertThat(turn.messages().getLast().content()).isEqualTo(OfflineInterpreter.REPLY);
        assertThat(topics.findAll()).extracting(Topic::getTitle).containsExactlyInAnyOrder("ABR", "BIG");
        assertThat(topics.findById(big.getId()).orElseThrow().getState()).isEqualTo(TopicState.WAITING_ON_OTHER);
    }

    @Test
    void historyIsReturnedInChronologicalOrder() {
        llmUnderstands("Réponse", note("Zeta", null, "x", null, null));
        assistant.send("premier");

        assertThat(assistant.history(10)).extracting(ChatMessageDto::content).containsExactly("premier", "Réponse");
        verify(ollama, never()).status();
    }
}
