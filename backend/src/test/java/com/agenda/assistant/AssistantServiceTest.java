package com.agenda.assistant;

import com.agenda.assistant.Extraction.Mention;
import com.agenda.assistant.Interpretation.Action;
import com.agenda.assistant.Operation.Field;
import com.agenda.llm.LlmUnavailableException;
import com.agenda.llm.LlmGateway;
import com.agenda.topic.Note;
import com.agenda.topic.NoteRepository;
import com.agenda.topic.Topic;
import com.agenda.topic.TopicRepository;
import com.agenda.topic.TopicState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatcher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Le parcours complet de l'agent, avec un LLM simulé et une vraie base SQLite de test. */
@SpringBootTest
class AssistantServiceTest {

    @Autowired AssistantService assistant;
    @Autowired TopicRepository topics;
    @Autowired NoteRepository notes;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean LlmGateway ollama;

    @BeforeEach
    void cleanDatabase() {
        jdbc.update("delete from chat_messages");
        jdbc.update("delete from signal_logs");
        jdbc.update("delete from topic_items");
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /**
     * Configure la passe 1 pour retourner une liste de mentions.
     * Le prompt principal (Interpretation) n'est pas appelé quand mentions.size() > 0.
     */
    private void pass1Returns(Mention... mentions) {
        when(ollama.chat(any(), any(), eq(Extraction.class)))
                .thenReturn(new Extraction(false, List.of(mentions)));
    }

    /**
     * Configure la passe 1 pour signaler une question pure. Le prompt principal (Interpretation)
     * est appelé en repli pour générer la réponse.
     */
    private void pass1IsQuestion(String pass2Reply, Action... pass2Actions) {
        when(ollama.chat(any(), any(), eq(Extraction.class)))
                .thenReturn(new Extraction(true, List.of()));
        when(ollama.chat(any(), any(), eq(Interpretation.class)))
                .thenReturn(new Interpretation(pass2Reply, List.of(pass2Actions)));
    }

    /**
     * Configure la passe 1 pour retourner une liste vide (aucun projet détecté). Le prompt principal
     * (Interpretation) est appelé en repli.
     */
    private void pass1ReturnsEmpty(String pass2Reply, Action... pass2Actions) {
        when(ollama.chat(any(), any(), eq(Extraction.class)))
                .thenReturn(new Extraction(false, List.of()));
        when(ollama.chat(any(), any(), eq(Interpretation.class)))
                .thenReturn(new Interpretation(pass2Reply, List.of(pass2Actions)));
    }

    private static Mention mention(String name, Long topicId, String excerpt) {
        return new Mention(name, excerpt, topicId, null);
    }

    private static Action note(String project, Long topicId, String excerpt, String state, String waitingOn) {
        return new Action("NOTE", project, topicId, excerpt, state, waitingOn, null, null, null, null, null, null);
    }

    private Topic existing(String title) {
        return topics.save(new Topic(title));
    }

    /** Message utilisateur d'un appel (le dernier) : pour la passe 2, c'est l'extrait du projet. */
    private static ArgumentMatcher<List<LlmGateway.Message>> userSays(String part) {
        return messages -> messages != null && !messages.isEmpty() && messages.getLast().content().contains(part);
    }

    /** La passe 2 retourne {@code operation} pour le projet dont l'extrait contient {@code excerptPart}. */
    private void pass2Returns(String excerptPart, Operation operation) {
        when(ollama.chat(argThat(userSays(excerptPart)), any(), eq(Operation.class))).thenReturn(operation);
    }

    private static Operation op(String kind, Field title, Field summary, Field nextStep, Field state, Field waitingOn,
                                Field due) {
        return new Operation(kind, null, title, summary, nextStep, state, waitingOn, null, due, null, null, null, null);
    }

    private static Operation merge(String target) {
        return new Operation("MERGE_INTO", target, null, null, null, null, null, null, null, null, null, null, null);
    }

    // ── Tests ─────────────────────────────────────────────────────────────────

    @Test
    void unknownProjectIsCreatedAfterCheckingTheDatabase() {
        pass1Returns(mention("Zeta", null, "Lancer Zeta"));

        var turn = assistant.send("Je commence le projet Zeta");

        assertThat(topics.findAll()).extracting(Topic::getTitle).containsExactly("Zeta");
        var reply = turn.messages().getLast();
        assertThat(reply.content()).isEqualTo("C'est noté.");
        assertThat(reply.changes()).singleElement().satisfies(c -> assertThat(c.kind()).isEqualTo(Change.Kind.CREATED));
        assertThat(turn.dashboard().next().topic().title()).isEqualTo("Zeta");
    }

    @Test
    void existingProjectIsUpdatedNeverDuplicated() {
        var big = existing("BIG");
        // Le modèle se trompe d'id et de casse : la base fait foi.
        pass1Returns(mention("big", 999L, "Pas de dispo de CSI"));

        assistant.send("Pas de dispo de CSI pour les qualifs de BIG cette semaine");

        assertThat(topics.findAll()).singleElement().satisfies(t -> {
            assertThat(t.getId()).isEqualTo(big.getId());
            // Note: state n'est pas changée via pass1 (Action.note sans state) → reste ACTIONABLE par défaut
        });
        assertThat(notes.findByTopicIdOrderByCreatedAtDesc(big.getId()))
                .singleElement().satisfies(n -> assertThat(n.getRawContent()).isEqualTo("Pas de dispo de CSI"));
    }

    @Test
    void severalProjectsInOneMessageStayIsolated() {
        var abr = existing("ABR");
        pass1Returns(
                mention("ABR", abr.getId(), "PR à relire"),
                mention("KIT", null, "attendre Paul"),
                mention("ABR", abr.getId(), "doublon extrait")); // doit être fusionné avec le premier ABR

        var turn = assistant.send("ABR - PR à relire\nKIT - attendre Paul");

        // ABR + KIT (pas de doublon ABR)
        assertThat(turn.messages().getLast().changes()).extracting(Change::title).containsExactly("ABR", "KIT");
        // La note d'ABR doit contenir les deux extraits fusionnés
        var abrNotes = notes.findByTopicIdOrderByCreatedAtDesc(abr.getId());
        assertThat(abrNotes).hasSize(1);
        assertThat(abrNotes.getFirst().getRawContent()).contains("PR à relire").contains("doublon extrait");
    }

    @Test
    void abrAndHyphenatedAtsClientBothExistingAreEachUpdatedEvenIfTheModelSwapsTheIds() {
        var abr = existing("ABR");
        var ats = existing("ats-client");
        // Spelling variants and swapped ids : only the names matter.
        pass1Returns(
                mention("ATS client", abr.getId(), "déploiement bloqué par CSI"),
                mention("abr", ats.getId(), "PR à relire"));

        var turn = assistant.send("Le déploiement d'ats-client est bloqué par CSI et il y a une PR à relire pour ABR");

        // ATS client → ats-client (via name match), abr → ABR (via name match) — résolution par nom pas par id
        assertThat(turn.messages().getLast().changes()).extracting(Change::title)
                .containsExactlyInAnyOrder("ats-client", "ABR");
        assertThat(topics.count()).isEqualTo(2);
    }

    @Test
    void existingAbrAndNewAtsClientInOneMessage() {
        var abr = existing("ABR");
        pass1Returns(
                mention("ABR", abr.getId(), "PR à relire"),
                mention("ats-client", null, "démarrer la migration"));

        var turn = assistant.send("ABR : PR à relire. Nouveau : ats-client, démarrer la migration");

        assertThat(turn.messages().getLast().changes()).extracting(Change::kind)
                .containsExactly(Change.Kind.UPDATED, Change.Kind.CREATED);
        assertThat(topics.findAll()).extracting(Topic::getTitle).containsExactlyInAnyOrder("ABR", "Ats-client");
    }

    @Test
    void modelPointingAtsClientAtAbrIsQuestionedWithoutLosingTheOtherProject() {
        var abr = existing("ABR");
        var kit = existing("KIT");
        // ats-client est inconnu mais le modèle suggère l'id d'ABR → ambiguïté → question
        // KIT est clair
        pass1Returns(
                mention("ats-client", abr.getId(), "démarrer"),
                mention("KIT", kit.getId(), "relire"));

        var question = assistant.send("ats-client démarre, KIT à relire").messages().getLast();

        assertThat(question.content()).startsWith("J'ai mis à jour KIT.").contains("« ats-client »");
        assertThat(question.options()).extracting(Clarification.Option::label)
                .containsExactly("ABR", "Nouveau projet « Ats-client »");
        assertThat(notes.findByTopicIdOrderByCreatedAtDesc(abr.getId())).isEmpty();

        assistant.clarify(question.id(), question.options().size() - 1);

        assertThat(topics.findAll()).extracting(Topic::getTitle).containsExactlyInAnyOrder("ABR", "KIT", "Ats-client");
        assertThat(notes.findByTopicIdOrderByCreatedAtDesc(abr.getId())).isEmpty();
    }

    @Test
    void withoutOllamaAbrAndAtsClientHeadersAreBothUnderstood() {
        var ats = existing("ats-client");
        when(ollama.chat(any(), any(), eq(Extraction.class)))
                .thenThrow(new LlmUnavailableException("down", null));

        assistant.send("ABR - relire la PR\nats-client : pas de dispo de CSI");

        assertThat(topics.findAll()).extracting(Topic::getTitle).containsExactlyInAnyOrder("ABR", "ats-client");
        assertThat(topics.findById(ats.getId()).orElseThrow().getState()).isEqualTo(TopicState.WAITING_ON_OTHER);
    }

    @Test
    void nicknameRecognisedByTheModelIsLearnedAsAlias() {
        var migration = existing("Migration Kube");
        pass1Returns(mention("migration kube", migration.getId(), "c'est parti"));
        assistant.send("on attaque la migration kube");

        pass1Returns(mention("Migration Kubernetes", migration.getId(), "suite"));
        assistant.send("la Migration Kubernetes avance");

        assertThat(topics.findById(migration.getId()).orElseThrow().aliases()).contains("Migration Kubernetes");
        assertThat(topics.count()).isEqualTo(1);
    }

    @Test
    void doubtfulProjectTriggersAQuestionThenTheAnswerIsAppliedAndRemembered() {
        var data = existing("BIG data");
        existing("BIG infra");
        pass1Returns(mention("big", null, "relancer CSI"));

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
        pass1Returns(mention("big", null, "c'est réglé"));
        assertThat(assistant.send("big avance").messages().getLast().options()).isEmpty();
        assertThat(notes.findByTopicIdOrderByCreatedAtDesc(data.getId())).hasSize(2);
    }

    @Test
    void typedAnswerToAQuestionIsUnderstoodWithoutTheModel() {
        existing("BIG data");
        var infra = existing("BIG infra");
        pass1Returns(mention("big", null, "relancer CSI"));
        assistant.send("faut relancer CSI pour big");

        var turn = assistant.send("big infra");

        // Pass 1 is called only once (for the first message) ; the second message is a typed answer to the question
        verify(ollama, times(1)).chat(any(), any(), eq(Extraction.class));
        assertThat(turn.messages().getLast().content()).contains("BIG infra");
        assertThat(notes.findByTopicIdOrderByCreatedAtDesc(infra.getId())).hasSize(1);
    }

    @Test
    void choosingNewProjectCreatesIt() {
        existing("BIG");
        // Le modèle prétend que « Zeta » est BIG : on demande plutôt que de corrompre BIG.
        pass1Returns(mention("Zeta", 1L, "démarrer"));
        var question = assistant.send("démarrer Zeta").messages().getLast();
        assertThat(question.options()).isNotEmpty();

        assistant.clarify(question.id(), question.options().size() - 1);

        assertThat(topics.findAll()).extracting(Topic::getTitle).containsExactlyInAnyOrder("BIG", "Zeta");
    }

    private Topic doneBudget() {
        var budget = existing("Budget");
        budget.setState(TopicState.DONE);
        return topics.save(budget);
    }

    @Test
    void completeOnAnAlreadyDoneProjectIsIgnored() {
        var budget = doneBudget();
        pass1Returns(mention("Budget", budget.getId(), "le budget est réglé"));
        pass2Returns("le budget est réglé", new Operation("COMPLETE", null, null, null, null, null, null, null, null, null, null, null, null));

        var reply = assistant.send("le budget est réglé").messages().getLast();

        assertThat(reply.changes()).isEmpty();
        assertThat(topics.findById(budget.getId()).orElseThrow().getState()).isEqualTo(TopicState.DONE);
        assertThat(notes.count()).isZero();
    }

    @Test
    void reopenOperationReactivatesADoneProject() {
        var budget = doneBudget();
        pass1Returns(mention("Budget", budget.getId(), "le budget reprend, revoir les chiffres"));
        pass2Returns("le budget reprend", op("REOPEN", null, null, Field.set("Revoir les chiffres"), null, null, null));

        var changes = assistant.send("le budget reprend, revoir les chiffres").messages().getLast().changes();

        assertThat(changes).singleElement().satisfies(c -> assertThat(c.kind()).isEqualTo(Change.Kind.REOPENED));
        var reopened = topics.findById(budget.getId()).orElseThrow();
        assertThat(reopened.getState()).isEqualTo(TopicState.ACTIONABLE);
        assertThat(reopened.getNextStep()).isEqualTo("Revoir les chiffres");
    }

    @Test
    void whenPass2GivesNothingAMentionIsJustANote() {
        var budget = doneBudget();
        // Aucune passe 2 simulée (le mock retourne null) : simple note, qui rouvre comme avant.
        pass1Returns(mention("Budget", budget.getId(), "réglé"));

        var changes = assistant.send("le budget est réglé").messages().getLast().changes();

        assertThat(changes).singleElement().satisfies(c -> assertThat(c.kind()).isEqualTo(Change.Kind.REOPENED));
        assertThat(notes.findByTopicIdOrderByCreatedAtDesc(budget.getId())).hasSize(1);
    }

    @Test
    void whenPass2IsUnavailableAMentionIsJustANote() {
        var big = existing("BIG");
        pass1Returns(mention("BIG", big.getId(), "avance bien"));
        when(ollama.chat(any(), any(), eq(Operation.class))).thenThrow(new LlmUnavailableException("down", null));

        var reply = assistant.send("BIG avance bien").messages().getLast();

        assertThat(reply.changes()).singleElement().satisfies(c -> assertThat(c.kind()).isEqualTo(Change.Kind.UPDATED));
        assertThat(notes.findByTopicIdOrderByCreatedAtDesc(big.getId())).hasSize(1);
    }

    // ── Passe 2 : un appel par projet, opérations explicites ──────────────────

    @Test
    @SuppressWarnings("unchecked")
    void eachProjectGetsItsOwnPass2CallSeeingOnlyItsOwnSheetAndExcerpt() {
        var abr = existing("ABR");
        abr.setNextStep("Relire la PR");
        topics.save(abr);
        var ats = existing("ats-client");
        pass1Returns(
                mention("ABR", abr.getId(), "PR terminée"),
                mention("ats-client", ats.getId(), "bloqué par CSI"));

        assistant.send("ABR : PR terminée. ats-client : bloqué par CSI");

        var captor = ArgumentCaptor.forClass(List.class);
        verify(ollama, times(2)).chat(captor.capture(), any(), eq(Operation.class));
        var abrPrompt = promptText(captor.getAllValues().get(0));
        var atsPrompt = promptText(captor.getAllValues().get(1));
        assertThat(abrPrompt).contains("titre : ABR", "Relire la PR", "PR terminée").doesNotContain("ats-client", "CSI");
        assertThat(atsPrompt).contains("titre : ats-client", "bloqué par CSI").doesNotContain("ABR", "Relire la PR");
    }

    private static String promptText(List<?> messages) {
        return String.join("\n", messages.subList(1, messages.size()).stream()
                .map(m -> ((LlmGateway.Message) m).content()).toList());
    }

    @Test
    void newProjectIsAnalysedFromAnEmptySheet() {
        pass1Returns(mention("Zeta", null, "démarrer Zeta pour le 2027-01-15"));
        pass2Returns("démarrer Zeta", op("UPDATE", null, null, Field.set("Cadrer Zeta"), null, null, Field.set("2027-01-15")));

        var change = assistant.send("démarrer Zeta pour le 2027-01-15").messages().getLast().changes().getFirst();

        assertThat(change.kind()).isEqualTo(Change.Kind.CREATED);
        var zeta = topics.findAll().getFirst();
        assertThat(zeta.getNextStep()).isEqualTo("Cadrer Zeta");
        assertThat(zeta.getDueOn()).hasToString("2027-01-15");
        @SuppressWarnings("unchecked")
        var captor = ArgumentCaptor.forClass(List.class);
        verify(ollama).chat(captor.capture(), any(), eq(Operation.class));
        assertThat(promptText(captor.getValue())).contains("NOUVEAU PROJET");
    }

    @Test
    void severalProjectsReceiveDifferentOperationsInOneMessage() {
        var abr = existing("ABR");
        abr.park(TopicState.WAITING_ON_OTHER, "Paul", java.time.LocalDateTime.now().plusDays(2));
        abr.setDueOn(java.time.LocalDate.now().plusDays(10));
        topics.save(abr);
        var ats = existing("ats-client");
        pass1Returns(
                mention("ABR", abr.getId(), "je n'attends plus Paul et plus d'échéance"),
                mention("ats-client", ats.getId(), "bloqué par CSI"));
        pass2Returns("je n'attends plus Paul", op("UPDATE", null, null, null, null, Field.clear(), Field.clear()));
        pass2Returns("bloqué par CSI", op("UPDATE", null, null, null, Field.set("WAITING_ON_OTHER"), Field.set("CSI"), null));

        var changes = assistant.send("ABR : je n'attends plus Paul et plus d'échéance. ats-client : bloqué par CSI")
                .messages().getLast().changes();

        assertThat(changes).extracting(Change::kind).containsExactly(Change.Kind.CLEARED, Change.Kind.WAITING);
        var abrNow = topics.findById(abr.getId()).orElseThrow();
        assertThat(abrNow.getState()).isEqualTo(TopicState.ACTIONABLE);
        assertThat(abrNow.getWaitingOn()).isNull();
        assertThat(abrNow.getDueOn()).isNull();
        var atsNow = topics.findById(ats.getId()).orElseThrow();
        assertThat(atsNow.getState()).isEqualTo(TopicState.WAITING_ON_OTHER);
        assertThat(atsNow.getWaitingOn()).isEqualTo("CSI");
    }

    @Test
    void renameKeepsTheOldNameAsAliasSoItStillResolves() {
        var abr = existing("ABR");
        pass1Returns(mention("ABR", abr.getId(), "renomme ABR en ABR-v2"));
        pass2Returns("renomme ABR", op("RENAME", Field.set("ABR-v2"), null, null, null, null, null));

        var change = assistant.send("renomme ABR en ABR-v2").messages().getLast().changes().getFirst();

        assertThat(change.kind()).isEqualTo(Change.Kind.RENAMED);
        assertThat(change.title()).isEqualTo("ABR-v2");
        var renamed = topics.findById(abr.getId()).orElseThrow();
        assertThat(renamed.getTitle()).isEqualTo("ABR-v2");
        assertThat(renamed.aliases()).containsExactly("ABR");
        assertThat(topics.count()).isEqualTo(1);

        // L'ancien nom désigne toujours le même projet : aucune question, aucun doublon.
        pass1Returns(mention("ABR", null, "PR à relire"));
        var reply = assistant.send("ABR : PR à relire").messages().getLast();
        assertThat(reply.options()).isEmpty();
        assertThat(topics.count()).isEqualTo(1);
    }

    @Test
    void aliasesCanBeAddedAndRemovedByConversation() {
        var ats = existing("ats-client");
        pass1Returns(mention("ats-client", ats.getId(), "ats-client s'appelle aussi ATS"));
        pass2Returns("s'appelle aussi", new Operation("UPDATE", null, null, null, null, null, null, null, null, null, null,
                List.of("ATS"), null));

        var added = assistant.send("ats-client s'appelle aussi ATS").messages().getLast().changes().getFirst();
        assertThat(added.kind()).isEqualTo(Change.Kind.ALIASED);
        assertThat(topics.findById(ats.getId()).orElseThrow().aliases()).containsExactly("ATS");

        pass1Returns(mention("ats-client", ats.getId(), "ne l'appelle plus ATS"));
        pass2Returns("ne l'appelle plus", new Operation("UPDATE", null, null, null, null, null, null, null, null, null, null,
                null, List.of("ATS")));
        assistant.send("ne l'appelle plus ATS");
        assertThat(topics.findById(ats.getId()).orElseThrow().aliases()).isEmpty();
    }

    private static Operation delete() {
        return new Operation("DELETE", null, null, null, null, null, null, null, null, null, null, null, null);
    }

    private static int option(ChatMessageDto question, String label) {
        return question.options().stream().map(Clarification.Option::label).toList().indexOf(label);
    }

    @Test
    void deleteAsksForConfirmationAndChangesNothing() {
        var abr = existing("ABR");
        notes.save(new Note(abr.getId(), "une vieille note"));
        pass1Returns(mention("ABR", abr.getId(), "supprime ABR"));
        pass2Returns("supprime", delete());

        var reply = assistant.send("supprime ABR").messages().getLast();

        assertThat(topics.findById(abr.getId())).isPresent();
        assertThat(notes.count()).isEqualTo(1);
        assertThat(reply.changes()).isEmpty();
        assertThat(reply.content()).contains("Tu confirmes la suppression de « ABR »");
        assertThat(reply.options()).extracting(Clarification.Option::label).containsExactly("Confirmer", "Annuler");
    }

    @Test
    void confirmingADeleteRemovesTheProjectAndItsNotes() {
        var abr = existing("ABR");
        var kit = existing("KIT");
        notes.save(new Note(abr.getId(), "note ABR"));
        notes.save(new Note(kit.getId(), "note KIT"));
        pass1Returns(mention("ABR", abr.getId(), "supprime ABR"));
        pass2Returns("supprime", delete());
        var question = assistant.send("supprime ABR").messages().getLast();

        var turn = assistant.clarify(question.id(), option(question, "Confirmer"));

        assertThat(topics.findAll()).extracting(Topic::getTitle).containsExactly("KIT");
        assertThat(notes.findAll()).extracting(Note::getTopicId).containsExactly(kit.getId());
        var reply = turn.messages().getLast();
        assertThat(reply.content()).contains("« ABR » est supprimé");
        assertThat(reply.options()).isEmpty();
        assertThat(reply.changes()).singleElement().satisfies(c -> {
            assertThat(c.kind()).isEqualTo(Change.Kind.DELETED);
            assertThat(c.topicId()).isNull();
        });
        // L'attente est levée : confirmer une deuxième fois n'est plus possible.
        assertThat(assistant.history(10)).allSatisfy(m -> assertThat(m.options()).isEmpty());
        assertThatThrownBy(() -> assistant.clarify(question.id(), 0)).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void cancellingADeleteChangesNothing() {
        var abr = existing("ABR");
        pass1Returns(mention("ABR", abr.getId(), "supprime ABR"));
        pass2Returns("supprime", delete());
        var question = assistant.send("supprime ABR").messages().getLast();

        var reply = assistant.clarify(question.id(), option(question, "Annuler")).messages().getLast();

        assertThat(topics.findById(abr.getId())).isPresent();
        assertThat(reply.content()).contains("je garde « ABR »");
        assertThat(reply.options()).isEmpty();
        assertThat(reply.changes()).isEmpty();
    }

    @Test
    void mergeAsksForConfirmationWithTheTargetResolvedFromTheDatabase() {
        var abr = existing("ABR");
        existing("ats-client");
        pass1Returns(mention("ABR", abr.getId(), "ABR fait maintenant partie de ATS client"));
        pass2Returns("fait maintenant partie", merge("ATS client"));

        var reply = assistant.send("ABR fait maintenant partie de ATS client").messages().getLast();

        assertThat(topics.count()).isEqualTo(2);
        assertThat(reply.content()).contains("Tu confirmes la fusion de « ABR » dans « ats-client »");
        assertThat(reply.options()).extracting(Clarification.Option::label).containsExactly("Confirmer", "Annuler");
    }

    @Test
    void confirmingAMergeMovesNotesAndAliasesToTheTargetAndRemovesTheSource() {
        var abr = existing("ABR");
        abr.addAlias("Abracadabra");
        topics.save(abr);
        var ats = existing("ats-client");
        ats.addAlias("abracadabra"); // déjà connu de la cible (casse différente) : pas dupliqué
        topics.save(ats);
        notes.save(new Note(abr.getId(), "note 1 d'ABR"));
        notes.save(new Note(abr.getId(), "note 2 d'ABR"));
        notes.save(new Note(ats.getId(), "note d'ats"));
        pass1Returns(new Mention("ABR", "ABR est absorbé par ats-client", abr.getId(), "MERGE_INTO:ats-client"));
        pass2Returns("absorbé", merge(null));
        var question = assistant.send("ABR est absorbé par ats-client").messages().getLast();

        var reply = assistant.clarify(question.id(), option(question, "Confirmer")).messages().getLast();

        assertThat(topics.findById(abr.getId())).isEmpty();
        var target = topics.findById(ats.getId()).orElseThrow();
        assertThat(target.aliases()).containsExactly("abracadabra", "ABR");
        assertThat(notes.findByTopicIdOrderByCreatedAtDesc(ats.getId())).extracting(Note::getRawContent)
                .containsExactlyInAnyOrder("note 1 d'ABR", "note 2 d'ABR", "note d'ats");
        assertThat(notes.findByTopicIdOrderByCreatedAtDesc(abr.getId())).isEmpty();
        assertThat(reply.content()).contains("« ABR » est fusionné dans « ats-client »");
        assertThat(reply.changes()).singleElement().satisfies(c -> {
            assertThat(c.kind()).isEqualTo(Change.Kind.MERGED);
            assertThat(c.topicId()).isEqualTo(ats.getId());
            assertThat(c.detail()).contains("2 notes déplacées").contains("alias ajoutés : ABR");
        });
        // Les noms de la source reconnaissent désormais la cible.
        pass1Returns(mention("Abracadabra", null, "relire la PR"));
        pass2Returns("relire", op("UPDATE", null, null, Field.set("Relire la PR"), null, null, null));
        assistant.send("Abracadabra : relire la PR");
        assertThat(topics.count()).isEqualTo(1);
        assertThat(topics.findById(ats.getId()).orElseThrow().getNextStep()).isEqualTo("Relire la PR");
    }

    @Test
    void cancellingAMergeChangesNothing() {
        var abr = existing("ABR");
        var ats = existing("ats-client");
        notes.save(new Note(abr.getId(), "note d'ABR"));
        pass1Returns(mention("ABR", abr.getId(), "ABR fait partie de ats-client"));
        pass2Returns("fait partie", merge("ats-client"));
        var question = assistant.send("ABR fait partie de ats-client").messages().getLast();

        var reply = assistant.clarify(question.id(), option(question, "Annuler")).messages().getLast();

        assertThat(topics.count()).isEqualTo(2);
        assertThat(topics.findById(ats.getId()).orElseThrow().aliases()).isEmpty();
        assertThat(notes.findByTopicIdOrderByCreatedAtDesc(abr.getId())).hasSize(1);
        assertThat(reply.content()).contains("je ne fusionne pas « ABR » dans « ats-client »");
    }

    @Test
    void mergeIntoAnUnknownProjectIsNotConfirmableAndSaysSo() {
        var abr = existing("ABR");
        pass1Returns(mention("ABR", abr.getId(), "ABR rejoint Zorglub"));
        pass2Returns("rejoint", merge("Zorglub"));

        var reply = assistant.send("ABR rejoint Zorglub").messages().getLast();

        assertThat(topics.count()).isEqualTo(1);
        assertThat(reply.options()).isEmpty();
        assertThat(reply.content()).contains("Je n'ai pas trouvé dans quel projet fusionner « ABR »").contains("Rien n'a été fusionné");
    }

    @Test
    void typedAnswersConfirmOrCancel() {
        for (var yes : List.of("oui", "Confirme", "ok, vas-y", "d'accord")) {
            var fresh = topics.save(new Topic("Alpha " + yes.length()));
            pass1Returns(mention(fresh.getTitle(), fresh.getId(), "supprime " + fresh.getTitle()));
            pass2Returns("supprime", delete());
            assistant.send("supprime " + fresh.getTitle());

            var turn = assistant.send(yes);

            assertThat(topics.findById(fresh.getId())).as(yes).isEmpty();
            assertThat(turn.messages()).hasSize(2); // la réponse tapée + la réponse de l'agent
            assertThat(turn.messages().getLast().content()).contains("est supprimé");
        }

        var abr = existing("ABR");
        for (var no : List.of("non", "Annule", "non merci", "laisse tomber")) {
            pass1Returns(mention("ABR", abr.getId(), "supprime ABR"));
            pass2Returns("supprime", delete());
            assistant.send("supprime ABR");

            var turn = assistant.send(no);

            assertThat(topics.findById(abr.getId())).as(no).isPresent();
            assertThat(turn.messages().getLast().content()).as(no).contains("je garde « ABR »");
        }
    }

    @Test
    void anythingElseTypedDuringAConfirmationIsANewMessageAndDropsTheRequest() {
        var abr = existing("ABR");
        pass1Returns(mention("ABR", abr.getId(), "supprime ABR"));
        pass2Returns("supprime", delete());
        var question = assistant.send("supprime ABR").messages().getLast();

        pass1Returns(mention("ABR", abr.getId(), "PR à relire"));
        pass2Returns("PR à relire", op("UPDATE", null, null, Field.set("Relire la PR"), null, null, null));
        var turn = assistant.send("en fait la PR d'ABR est à relire");

        assertThat(topics.findById(abr.getId())).isPresent();
        assertThat(turn.messages().getLast().options()).isEmpty();
        assertThat(assistant.history(10).stream().filter(m -> m.id().equals(question.id())).findFirst().orElseThrow().options())
                .isEmpty();
    }

    @Test
    void destructiveRequestOnAnUnknownProjectCreatesNothing() {
        pass1Returns(mention("Zeta", null, "supprime Zeta"));
        pass2Returns("supprime", delete());

        var reply = assistant.send("supprime Zeta").messages().getLast();

        assertThat(topics.count()).isZero();
        assertThat(reply.options()).isEmpty();
    }

    @Test
    void destructiveRequestAndOtherUpdatesComeTogether() {
        var abr = existing("ABR");
        var kit = existing("KIT");
        pass1Returns(mention("ABR", abr.getId(), "supprime ABR"), mention("KIT", kit.getId(), "relire la PR de KIT"));
        pass2Returns("supprime", delete());
        pass2Returns("relire", op("UPDATE", null, null, Field.set("Relire la PR"), null, null, null));

        var reply = assistant.send("supprime ABR et relire la PR de KIT").messages().getLast();

        assertThat(reply.changes()).extracting(Change::title).containsExactly("KIT");
        assertThat(topics.findById(abr.getId())).isPresent();
        assertThat(reply.content()).startsWith("C'est noté.").contains("Tu confirmes la suppression de « ABR »");
        assertThat(reply.options()).extracting(Clarification.Option::label).containsExactly("Confirmer", "Annuler");
    }

    @Test
    void severalRequestsAreConfirmedOneAfterTheOther() {
        var abr = existing("ABR");
        var kit = existing("KIT");
        pass1Returns(mention("ABR", abr.getId(), "supprime ABR"), mention("KIT", kit.getId(), "supprime KIT"));
        pass2Returns("supprime ABR", delete());
        pass2Returns("supprime KIT", delete());
        var first = assistant.send("supprime ABR et KIT").messages().getLast();
        assertThat(first.content()).contains("suppression de « ABR »");

        var second = assistant.clarify(first.id(), option(first, "Confirmer")).messages().getLast();
        assertThat(topics.findById(abr.getId())).isEmpty();
        assertThat(second.content()).contains("« ABR » est supprimé").contains("suppression de « KIT »");
        assertThat(topics.findById(kit.getId())).isPresent();

        var last = assistant.clarify(second.id(), option(second, "Annuler")).messages().getLast();
        assertThat(topics.findById(kit.getId())).isPresent();
        assertThat(last.options()).isEmpty();
    }

    @Test
    void confirmationWaitsForTheProjectQuestionsToBeSettled() {
        var abr = existing("ABR");
        existing("BIG data");
        existing("BIG infra");
        pass1Returns(mention("ABR", abr.getId(), "supprime ABR"), mention("big", null, "relancer CSI"));
        pass2Returns("supprime", delete());
        pass2Returns("relancer", op("UPDATE", null, null, Field.set("Relancer CSI"), null, null, null));

        var question = assistant.send("supprime ABR et relancer CSI pour big").messages().getLast();
        assertThat(question.content()).contains("tu parles de quel projet");
        assertThat(topics.findById(abr.getId())).isPresent();

        var confirmation = assistant.clarify(question.id(), option(question, "BIG data")).messages().getLast();
        assertThat(confirmation.content()).contains("Tu confirmes la suppression de « ABR »");
        assertThat(confirmation.options()).extracting(Clarification.Option::label).containsExactly("Confirmer", "Annuler");

        assistant.clarify(confirmation.id(), 0);
        assertThat(topics.findById(abr.getId())).isEmpty();
    }

    @Test
    void confirmingARequestWhoseProjectDisappearedChangesNothing() {
        var abr = existing("ABR");
        pass1Returns(mention("ABR", abr.getId(), "supprime ABR"));
        pass2Returns("supprime", delete());
        var question = assistant.send("supprime ABR").messages().getLast();
        topics.deleteById(abr.getId());

        var reply = assistant.clarify(question.id(), 0).messages().getLast();

        assertThat(reply.content()).contains("n'existe plus");
        assertThat(reply.changes()).isEmpty();
    }

    @Test
    void invalidConfirmationOptionIsRejectedAndKeepsTheQuestion() {
        var abr = existing("ABR");
        pass1Returns(mention("ABR", abr.getId(), "supprime ABR"));
        pass2Returns("supprime", delete());
        var question = assistant.send("supprime ABR").messages().getLast();

        assertThatThrownBy(() -> assistant.clarify(question.id(), 5)).isInstanceOf(ResponseStatusException.class);

        assertThat(topics.findById(abr.getId())).isPresent();
        assertThat(assistant.history(10).getLast().options()).hasSize(2);
    }

    @Test
    void pass2RunsOnlyAfterTheUserAnswersTheClarification() {
        var data = existing("BIG data");
        existing("BIG infra");
        pass1Returns(mention("big", null, "relancer CSI"));
        pass2Returns("relancer CSI", op("UPDATE", null, null, Field.set("Relancer CSI"), null, null, null));

        var question = assistant.send("faut relancer CSI pour big").messages().getLast();
        verify(ollama, never()).chat(any(), any(), eq(Operation.class));

        var dataOption = question.options().stream().map(Clarification.Option::label).toList().indexOf("BIG data");
        assistant.clarify(question.id(), dataOption);

        verify(ollama, times(1)).chat(any(), any(), eq(Operation.class));
        assertThat(topics.findById(data.getId()).orElseThrow().getNextStep()).isEqualTo("Relancer CSI");
    }

    @Test
    void clarificationKeepsTheRemainingMentionsAndAnalysesThemOnTheirTurn() {
        existing("BIG data");
        existing("BIG infra");
        existing("KIT alpha");
        existing("KIT beta");
        pass1Returns(mention("big", null, "relancer CSI"), mention("kit", null, "relire la PR"));
        pass2Returns("relancer CSI", op("UPDATE", null, null, Field.set("Relancer CSI"), null, null, null));
        pass2Returns("relire la PR", op("UPDATE", null, null, Field.set("Relire la PR"), null, null, null));

        var first = assistant.send("relancer CSI pour big, relire la PR de kit").messages().getLast();
        assertThat(first.content()).contains("« big »");

        var bigOption = first.options().stream().map(Clarification.Option::label).toList().indexOf("BIG infra");
        var second = assistant.clarify(first.id(), bigOption).messages().getLast();
        assertThat(second.content()).contains("C'est noté pour BIG infra.").contains("« kit »");

        var kitOption = second.options().stream().map(Clarification.Option::label).toList().indexOf("KIT beta");
        var last = assistant.clarify(second.id(), kitOption).messages().getLast();

        assertThat(last.content()).contains("KIT beta");
        assertThat(topics.findAll()).filteredOn(t -> t.getNextStep() != null).extracting(Topic::getTitle)
                .containsExactlyInAnyOrder("BIG infra", "KIT beta");
    }

    @Test
    void questionsDoNotChangeAnything() {
        existing("BIG");
        pass1IsQuestion("Commence par BIG.");

        var turn = assistant.send("je fais quoi maintenant ?");

        assertThat(turn.messages().getLast().content()).isEqualTo("Commence par BIG.");
        assertThat(turn.messages().getLast().changes()).isEmpty();
        assertThat(notes.count()).isZero();
    }

    @Test
    void withoutOllamaTheAgentStillUnderstandsHeadersAndKnownNames() {
        var big = existing("BIG");
        when(ollama.chat(any(), any(), eq(Extraction.class)))
                .thenThrow(new LlmUnavailableException("down", null));

        var turn = assistant.send("ABR - relire la PR\nBIG : pas de dispo de CSI");

        assertThat(turn.messages().getLast().content()).isEqualTo(OfflineInterpreter.REPLY);
        assertThat(topics.findAll()).extracting(Topic::getTitle).containsExactlyInAnyOrder("ABR", "BIG");
        assertThat(topics.findById(big.getId()).orElseThrow().getState()).isEqualTo(TopicState.WAITING_ON_OTHER);
    }

    @Test
    void historyIsReturnedInChronologicalOrder() {
        pass1Returns(mention("Zeta", null, "x"));
        assistant.send("premier");

        assertThat(assistant.history(10)).extracting(ChatMessageDto::content).containsExactly("premier", "C'est noté.");
        verify(ollama, never()).status();
    }

    // ── Nouveaux tests passe 1 ────────────────────────────────────────────────

    @Test
    void twoMentionsOfSameProjectAreMergedIntoOneNoteWithCombinedExcerpt() {
        var abr = existing("ABR");
        // La passe 1 retourne la même mention deux fois (noms différents, même projet)
        pass1Returns(
                mention("ABR", abr.getId(), "relire la PR"),
                mention("abr", abr.getId(), "revoir les tests"));

        var turn = assistant.send("ABR : relire la PR. Aussi, abr : revoir les tests.");

        // Une seule note pour ABR
        assertThat(turn.messages().getLast().changes()).hasSize(1).extracting(Change::title).containsExactly("ABR");
        var abrNotes = notes.findByTopicIdOrderByCreatedAtDesc(abr.getId());
        assertThat(abrNotes).hasSize(1);
        assertThat(abrNotes.getFirst().getRawContent()).contains("relire la PR").contains("revoir les tests");
    }

    @Test
    void ambiguousMentionWithClearOtherProjectStillUpdatesTheClearOne() {
        var abr = existing("ABR");
        var kit1 = existing("KIT alpha");
        var kit2 = existing("KIT beta");
        // "kit" est ambigu (deux projets KIT), mais ABR est clair
        pass1Returns(
                mention("ABR", abr.getId(), "PR terminée"),
                mention("kit", null, "bloqué"));

        var question = assistant.send("ABR PR terminée, kit bloqué").messages().getLast();

        // ABR est mis à jour malgré l'ambiguïté de kit
        assertThat(question.content()).startsWith("J'ai mis à jour ABR.").contains("« kit »");
        assertThat(notes.findByTopicIdOrderByCreatedAtDesc(abr.getId())).hasSize(1);
    }

    @Test
    void pass1EmptyMentionsFallsBackToMainPrompt() {
        existing("BIG");
        // Passe 1 ne trouve rien → repli vers le prompt principal
        pass1ReturnsEmpty("OK", note("BIG", null, "avance bien", null, null));

        var turn = assistant.send("ça avance bien");

        assertThat(turn.messages().getLast().content()).isEqualTo("OK");
        verify(ollama, times(1)).chat(any(), any(), eq(Extraction.class));
        verify(ollama, times(1)).chat(any(), any(), eq(Interpretation.class));
    }

    @Test
    void pass1QuestionCallsMainPromptForReply() {
        existing("BIG");
        pass1IsQuestion("Commence par BIG.", note("BIG", null, "avance", null, null));

        var turn = assistant.send("quoi faire ?");

        verify(ollama, times(1)).chat(any(), any(), eq(Extraction.class));
        verify(ollama, times(1)).chat(any(), any(), eq(Interpretation.class));
        assertThat(turn.messages().getLast().content()).isEqualTo("Commence par BIG.");
    }
}
