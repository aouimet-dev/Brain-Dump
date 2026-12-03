package com.agenda.assistant;

import com.agenda.assistant.Clarification.Option;
import com.agenda.assistant.Extraction.Mention;
import com.agenda.assistant.TopicResolver.Resolution;
import com.agenda.llm.LlmUnavailableException;
import com.agenda.llm.LlmGateway;
import com.agenda.llm.LlmGateway.Message;
import com.agenda.planning.DashboardService;
import com.agenda.planning.PriorityEngine;
import com.agenda.topic.Note;
import com.agenda.topic.NoteRepository;
import com.agenda.topic.Topic;
import com.agenda.topic.TopicRepository;
import com.agenda.topic.TopicService;
import com.agenda.topic.TopicState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * L'agent : comprend un message en langage naturel en deux passes (passe 1 : de quels projets parle-t-il ;
 * passe 2 : un appel par projet résolu pour savoir quoi changer), valide contre la base de quel(s) projet(s)
 * il s'agit (existant, nouveau ou à clarifier), applique les changements et répond (passe 3, en streaming).
 *
 * <p>En mode streaming ({@link #stream}), la passe 3 rédige la réponse finale après application des changements,
 * token par token, à partir des {@link Change} réellement appliqués ; la réflexion du modèle n'est jamais persistée
 * et le message assistant n'est enregistré qu'une fois la réponse complète. Une question de clarification ou de
 * confirmation reste le texte du code (aucun LLM).
 *
 * <p>Les appels au LLM (lents) se font hors transaction ; lecture et écriture sont chacune dans leur transaction.
 * Supprimer / fusionner ne s'exécute jamais sur le message d'origine : cela produit une confirmation
 * (message assistant avec état en attente « Confirmer / Annuler », voir {@link Clarification}) exécutée seulement
 * si l'utilisateur confirme.
 */
@Service
public class AssistantService {

    private static final Logger log = LoggerFactory.getLogger(AssistantService.class);
    private static final int RECENT_DONE = 10;

    private final LlmGateway ollama;
    private final TopicRepository topics;
    private final NoteRepository notes;
    private final TopicService topicService;
    private final ChatMessageRepository chat;
    private final DashboardService dashboard;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final JsonNode schema;
    private final JsonNode pass1Schema;
    private final JsonNode pass2Schema;

    AssistantService(LlmGateway ollama, TopicRepository topics, NoteRepository notes, TopicService topicService,
                     ChatMessageRepository chat, DashboardService dashboard, ObjectMapper json, PlatformTransactionManager txManager, Clock clock) {
        this.ollama = ollama;
        this.topics = topics;
        this.notes = notes;
        this.topicService = topicService;
        this.chat = chat;
        this.dashboard = dashboard;
        this.json = json;
        this.tx = new TransactionTemplate(txManager);
        this.clock = clock;
        this.schema = json.readTree(Interpretation.SCHEMA);
        this.pass1Schema = json.readTree(Extraction.SCHEMA);
        this.pass2Schema = json.readTree(Operation.SCHEMA);
    }

    private record Context(List<Topic> topics, List<PriorityEngine.Ranked> ranked, List<Message> history,
                           ChatMessage openQuestion) { }

    /** Ce que {@link #execute} a appliqué : les changements, le texte du code et ce qui reste en attente. */
    private record Applied(List<Change> changes, String text, Clarification pending, boolean compose) { }

    private static final Consumer<AssistantEvent> SILENT = _ -> { };

    private static AssistantEvent step(String text) {
        return new AssistantEvent.Step(text);
    }

    /** Une mention de projet et ce qu'il faut y changer ({@code operation} null : pas encore analysée, en doute). */
    private record Step(Mention mention, Operation operation) { }

    private record Plan(String reply, List<Step> steps) {

        /** Ancien format (mode hors-ligne, prompt principal) : une action = une mention + une opération. */
        static Plan of(Interpretation interpretation) {
            var steps = interpretation.actions().stream()
                    .map(a -> new Step(new Mention(a.project(), a.excerpt(), a.topicId(), null), Operation.fromAction(a)))
                    .toList();
            return new Plan(interpretation.reply(), steps);
        }
    }

    /** Réponse à une clarification : le projet choisi (ou créé), ce qui reste à trancher et les confirmations en attente. */
    private record Chosen(Topic topic, boolean created, Mention mention, List<Mention> rest, List<DestructiveRequest> requests) { }

    public List<ChatMessageDto> history(int limit) {
        return tx.execute(_ -> chat.findByOrderByIdDesc(Limit.of(limit)).reversed().stream().map(this::dto).toList());
    }

    /** Version non streamée : la réponse est le texte produit par le code, sans passe 3. */
    public AssistantTurn send(String content) {
        return converse(content, null);
    }

    /**
     * Version streamée : annonce sa progression à {@code events} ({@code step}, {@code thinking}, {@code token}) et
     * retourne le tour final ; l'appelant émet {@code done} / {@code error}. Si {@code events} lève
     * {@link StreamAbortedException} (client parti), le traitement s'arrête ; si des changements étaient déjà
     * appliqués, le message assistant est quand même enregistré (avec le texte du code) avant de relancer l'exception.
     */
    public AssistantTurn stream(String content, Consumer<AssistantEvent> events) {
        return converse(content, events);
    }

    private AssistantTurn converse(String content, Consumer<AssistantEvent> streaming) {
        var live = streaming != null;
        var events = live ? streaming : SILENT;
        var text = content.strip();
        var context = tx.execute(_ -> loadContext());

        // Réponse tapée à une question en suspens (« big data », « nouveau ») : on tranche sans passe 1.
        if (context.openQuestion() != null) {
            var clarification = read(context.openQuestion().getPending());
            var choice = matchOption(text, clarification);
            if (choice >= 0) {
                var user = tx.execute(_ -> chat.save(new ChatMessage(ChatMessage.Role.USER, text, null, null)));
                events.accept(step("Je prends ta réponse en compte…"));
                var reply = answer(context.openQuestion().getId(), choice);
                events.accept(new AssistantEvent.Token(reply.getContent()));
                return turn(List.of(dto(user), dto(reply)));
            }
        }

        var user = tx.execute(_ -> {
            if (context.openQuestion() != null) chat.findById(context.openQuestion().getId()).ifPresent(ChatMessage::clearPending);
            return chat.save(new ChatMessage(ChatMessage.Role.USER, text, null, null));
        });

        Plan plan;
        var offline = false;
        try {
            events.accept(step("Je cherche les projets dont tu parles…"));
            var pass1Prompt = Pass1PromptBuilder.build(text, context.topics(), context.ranked(), context.history(), now());
            var extraction = ollama.chat(pass1Prompt, pass1Schema, Extraction.class);
            log.debug("Passe 1 : {} mention(s), question={}", extraction.mentions().size(), extraction.question());
            plan = plan(text, extraction, context.topics(), events);
        } catch (LlmUnavailableException e) {
            log.warn("{} : mode hors-ligne", e.getMessage());
            events.accept(step("Ollama est indisponible : je passe en mode hors-ligne."));
            plan = Plan.of(OfflineInterpreter.interpret(text, context.topics()));
            offline = true;
        }

        var finalPlan = plan;
        if (!live) {
            var reply = tx.execute(_ -> {
                var applied = execute(text, finalPlan);
                return persist(applied, applied.text());
            });
            return turn(List.of(dto(user), dto(reply)));
        }
        if (!finalPlan.steps().isEmpty()) events.accept(step("J'applique les changements…"));
        var applied = tx.execute(_ -> execute(text, finalPlan));
        // Hors-ligne : Ollama vient de répondre « indisponible », inutile de le rappeler pour la réponse (texte du code).
        var reply = conclude(text, applied, offline, context.history(), events);
        return turn(List.of(dto(user), dto(reply)));
    }

    /** L'utilisateur a choisi une option de la question en suspens (bouton) : un projet, ou Confirmer / Annuler. */
    public AssistantTurn clarify(long messageId, int option) {
        return turn(List.of(dto(answer(messageId, option))));
    }

    private AssistantTurn turn(List<ChatMessageDto> messages) {
        return new AssistantTurn(messages, dashboard.dashboard());
    }

    private Context loadContext() {
        var known = knownTopics();
        var recent = chat.findByOrderByIdDesc(Limit.of(PromptBuilder.HISTORY)).reversed();
        var history = recent.stream()
                .map(m -> m.getRole() == ChatMessage.Role.USER ? Message.user(m.getContent()) : Message.assistant(m.getContent()))
                .toList();
        var openQuestion = chat.findFirstByRoleOrderByIdDesc(ChatMessage.Role.ASSISTANT)
                .filter(m -> m.getPending() != null)
                .orElse(null);
        return new Context(known, PriorityEngine.rank(known, now()), history, openQuestion);
    }

    /** Projets ouverts + derniers terminés (pour pouvoir les rouvrir en en parlant). */
    private List<Topic> knownTopics() {
        var open = topics.findByStateNotOrderByUpdatedAtDesc(TopicState.DONE);
        var done = topics.findAll().stream()
                .filter(t -> t.getState() == TopicState.DONE)
                .sorted(Comparator.comparing(Topic::getUpdatedAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(RECENT_DONE);
        return new ArrayList<>(Stream.concat(open.stream(), done).toList());
    }

    // ── Passe 3 : la réponse (hors transaction) ──────────────────────────────────────────────────────

    /** Rédige (ou reprend du code) la réponse, puis l'enregistre : le message n'existe en base qu'une fois complet. */
    private ChatMessage conclude(String message, Applied applied, boolean offline, List<Message> history,
                                 Consumer<AssistantEvent> events) {
        String text;
        try {
            if (applied.compose() && !offline) {
                events.accept(step("Je rédige la réponse…"));
                text = compose(message, applied, history, events);
            } else {
                text = applied.text();
                events.accept(new AssistantEvent.Token(text));
            }
        } catch (StreamAbortedException e) {
            // Les changements sont déjà en base : on garde la conversation cohérente avant de s'arrêter.
            tx.execute(_ -> persist(applied, applied.text()));
            throw e;
        }
        var finalText = text;
        return tx.execute(_ -> persist(applied, finalText));
    }

    /**
     * Streame la réponse du modèle (réflexion → {@code thinking}, texte → {@code token}). Si le modèle échoue ou ne dit
     * rien, le texte du code prend le relais (émis en un seul {@code token} si rien n'avait encore été émis).
     */
    private String compose(String message, Applied applied, List<Message> history, Consumer<AssistantEvent> events) {
        var streamed = new StringBuilder();
        try {
            var view = tx.execute(_ -> {
                var known = knownTopics();
                return new Context(known, PriorityEngine.rank(known, now()), history, null);
            });
            var prompt = Pass3PromptBuilder.build(message, applied.changes(), view.topics(), view.ranked(), history, now());
            ollama.stream(prompt)
                    .doOnNext(chunk -> {
                        if (!chunk.thinking().isEmpty()) events.accept(new AssistantEvent.Thinking(chunk.thinking()));
                        var piece = streamed.isEmpty() ? chunk.content().stripLeading() : chunk.content();
                        if (!piece.isEmpty()) {
                            streamed.append(piece);
                            events.accept(new AssistantEvent.Token(piece));
                        }
                    })
                    .blockLast();
        } catch (StreamAbortedException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("Passe 3 impossible ({}) : réponse du code", e.getMessage());
            // Un texte partiel déjà affiché est remplacé par le message complet (`done`) ; sinon on émet le texte du code.
            return fallback(applied, !streamed.isEmpty(), events);
        }
        var composed = streamed.toString().strip();
        return composed.isEmpty() ? fallback(applied, false, events) : composed;
    }

    private static String fallback(Applied applied, boolean partialAlreadyEmitted, Consumer<AssistantEvent> events) {
        if (!partialAlreadyEmitted) events.accept(new AssistantEvent.Token(applied.text()));
        return applied.text();
    }

    // ── Passes 1 → 2 (hors transaction) ──────────────────────────────────────────────────────────────

    /**
     * Passe 2 : une opération par mention. Les mentions sont fusionnées par projet (un seul appel et une seule
     * note par projet), résolues déterministiquement, puis chaque projet certain (existant ou nouveau) est analysé
     * seul. Les mentions douteuses restent sans opération : elles seront analysées après la réponse de l'utilisateur.
     *
     * <p>Une question pure, ou aucune mention, retombe sur le prompt principal (la réponse libre viendra de la passe 3).
     */
    private Plan plan(String message, Extraction extraction, List<Topic> known, Consumer<AssistantEvent> events) {
        if (extraction.question() || extraction.mentions().isEmpty()) {
            return Plan.of(mainPrompt(message, known));
        }
        var steps = new ArrayList<Step>();
        for (var mention : mergeMentions(message, extraction.mentions(), known)) {
            steps.add(new Step(mention, analyse(message, mention, known, events)));
        }
        return new Plan("", steps);
    }

    private Interpretation mainPrompt(String message, List<Topic> known) {
        var prompt = PromptBuilder.build(message, known, PriorityEngine.rank(known, now()), List.of(), now());
        try {
            return ollama.chat(prompt, schema, Interpretation.class);
        } catch (LlmUnavailableException e) {
            return OfflineInterpreter.interpret(message, known);
        }
    }

    /** L'opération pour cette mention, ou null si le projet visé est encore douteux. */
    private Operation analyse(String message, Mention mention, List<Topic> known, Consumer<AssistantEvent> events) {
        var resolution = TopicResolver.resolve(mention.mention(), mention.suggestedTopicId(), known);
        if (resolution instanceof Resolution.Ambiguous(var _, var candidates) && !candidates.isEmpty()) return null;
        var topic = resolution instanceof Resolution.Existing(var existing, var _) ? existing : null;
        events.accept(step("Analyse de « " + (topic == null ? mention.mention() : topic.getTitle()) + " »…"));
        return pass2(message, mention, topic);
    }

    /** Un appel LLM pour UN projet : sa fiche (ou « nouveau ») et son extrait seulement. */
    private Operation pass2(String message, Mention mention, Topic topic) {
        try {
            var operation = ollama.chat(Pass2PromptBuilder.build(mention, topic, message, now()), pass2Schema, Operation.class);
            return operation == null ? Operation.note() : operation;
        } catch (LlmUnavailableException e) {
            log.warn("{} : passe 2 impossible pour « {} », simple note", e.getMessage(), mention.mention());
            return Operation.note();
        }
    }

    /** Fusionne les extraits des mentions qui désignent le même projet (ordre d'apparition conservé). */
    private static List<Mention> mergeMentions(String message, List<Mention> mentions, List<Topic> known) {
        var merged = new LinkedHashMap<String, Mention>();
        for (var m : mentions) {
            var current = new Mention(m.mention(), m.effectiveExcerpt(message), m.suggestedTopicId(), m.relation());
            merged.merge(resolvedKey(m, known), current, (a, b) -> new Mention(a.mention(), a.excerpt() + " ; " + b.excerpt(),
                    a.suggestedTopicId(), a.relation() != null && !a.relation().isBlank() ? a.relation() : b.relation()));
        }
        return List.copyOf(merged.values());
    }

    /** Clé de déduplication : id du projet si résolu de façon certaine, sinon la mention normalisée. */
    private static String resolvedKey(Mention m, List<Topic> known) {
        if (m.suggestedTopicId() != null) {
            var byId = known.stream().filter(t -> t.getId().equals(m.suggestedTopicId())).findFirst();
            if (byId.isPresent()) {
                // Vérifie que le nom correspond bien (nom exact prioritaire sur l'id suggéré par le modèle).
                var sim = Names.similarity(m.mention(), byId.get().getTitle());
                var matchById = sim >= TopicResolver.MAYBE
                        || byId.get().names().anyMatch(n -> Names.similarity(m.mention(), n) >= TopicResolver.MAYBE);
                if (matchById) return "id:" + m.suggestedTopicId();
            }
        }
        // Résolution par nom parmi les projets connus.
        var byName = known.stream()
                .filter(t -> t.names().anyMatch(n -> Names.similarity(m.mention(), n) >= TopicResolver.SURE))
                .findFirst();
        return byName.map(t -> "id:" + t.getId()).orElse("mention:" + Names.key(m.mention()));
    }

    // ── Application (dans une transaction) ───────────────────────────────────────────────────────────

    /** Applique le plan et construit le message de réponse du code (sans l'enregistrer : voir {@link #persist}). */
    private Applied execute(String message, Plan plan) {
        var known = knownTopics();
        var changes = new ArrayList<Change>();
        var requests = new ArrayList<DestructiveRequest>();
        var unsure = new ArrayList<Mention>();
        Resolution.Ambiguous firstDoubt = null;
        var touched = new HashSet<Long>();

        for (var step : plan.steps()) {
            var mention = step.mention();
            var operation = step.operation() == null ? Operation.note() : step.operation();
            switch (TopicResolver.resolve(mention.mention(), mention.suggestedTopicId(), known)) {
                case Resolution.Existing(var topic, var viaAlias) -> {
                    if (!touched.add(topic.getId())) continue; // une seule opération par projet
                    if (operation.destructive()) {
                        request(topic, operation, mention, known, message).ifPresent(requests::add);
                        continue;
                    }
                    if (topic.getState() == TopicState.DONE && operation.parsedKind() == Operation.Kind.COMPLETE) continue;
                    if (viaAlias) topic.addAlias(mention.mention().strip());
                    changes.add(apply(topic, operation, false, mention, message));
                }
                case Resolution.Create(var title) -> {
                    if (!operation.destructive()) changes.add(create(title, operation, mention, message, known, touched));
                }
                case Resolution.Ambiguous(var _, var candidates) when candidates.isEmpty() -> {
                    // Tout premier projet, sans nom explicite : on le nomme d'après le message.
                    if (!operation.destructive()) {
                        changes.add(create(Names.title(mention.effectiveExcerpt(message)), operation, mention, message, known, touched));
                    }
                }
                case Resolution.Ambiguous doubt -> {
                    unsure.add(mention);
                    if (firstDoubt == null) firstDoubt = doubt;
                }
            }
        }

        var notice = unresolvedNotice(requests);
        var toConfirm = confirmable(requests);
        if (firstDoubt == null) {
            var pending = toConfirm.isEmpty() ? null : Clarification.confirmation(toConfirm);
            var base = plan.reply().isBlank() ? "C'est noté." : plan.reply();
            var lead = requests.isEmpty() || !changes.isEmpty() ? base : "";
            // Seule une réponse « simple » est rédigée par le modèle : une question posée par le code reste telle quelle.
            return new Applied(changes, say(lead, notice, pending == null ? "" : pending.question()), pending,
                    pending == null && notice.isBlank());
        }
        // Les confirmations attendent que les projets douteux soient tranchés.
        var pending = new Clarification(firstDoubt.mention(),
                options(firstDoubt.mention(), firstDoubt.candidates(), unsure.getFirst(), message), unsure, toConfirm);
        return new Applied(changes, say(changes.isEmpty() ? "" : "J'ai mis à jour " + titles(changes) + ".", notice, pending.question()),
                pending, false);
    }

    /** Enregistre le message assistant : {@code text} est la réponse complète. */
    private ChatMessage persist(Applied applied, String text) {
        return chat.save(new ChatMessage(ChatMessage.Role.ASSISTANT, text, write(applied.changes()),
                applied.pending() == null ? null : write(applied.pending())));
    }

    private Change create(String title, Operation operation, Mention mention, String message, List<Topic> known,
                          HashSet<Long> touched) {
        var topic = topics.save(new Topic(title));
        known.add(topic);
        touched.add(topic.getId());
        return apply(topic, operation, true, mention, message);
    }

    private Change apply(Topic topic, Operation operation, boolean created, Mention mention, String message) {
        var change = TopicUpdater.apply(topic, operation, created, now());
        notes.save(new Note(topic.getId(), mention.effectiveExcerpt(message)));
        return change;
    }

    /**
     * La demande à confirmer pour un DELETE / MERGE_INTO. Rien n'est modifié ici.
     * La cible d'une fusion vient de l'opération, sinon de la relation « MERGE_INTO:nom » de la passe 1.
     */
    private Optional<DestructiveRequest> request(Topic topic, Operation operation, Mention mention, List<Topic> known,
                                                 String message) {
        var excerpt = mention.effectiveExcerpt(message);
        if (operation.parsedKind() == Operation.Kind.DELETE) {
            return Optional.of(new DestructiveRequest(DestructiveRequest.Kind.DELETE, topic.getId(), topic.getTitle(), null, null, excerpt));
        }
        var wanted = Optional.ofNullable(operation.mergeTarget()).map(String::strip).filter(s -> !s.isEmpty())
                .or(() -> Optional.ofNullable(mention.relation()).filter(r -> r.contains(":"))
                        .map(r -> r.substring(r.indexOf(':') + 1).strip()).filter(s -> !s.isEmpty()));
        Long targetId = null;
        var targetTitle = wanted.orElse(null);
        if (wanted.isPresent()) {
            var others = known.stream().filter(t -> !t.getId().equals(topic.getId())).toList();
            if (TopicResolver.resolve(wanted.get(), null, others) instanceof Resolution.Existing(var target, var _)) {
                targetId = target.getId();
                targetTitle = target.getTitle();
            }
        }
        return Optional.of(new DestructiveRequest(DestructiveRequest.Kind.MERGE_INTO, topic.getId(), topic.getTitle(),
                targetId, targetTitle, excerpt));
    }

    /** Les demandes qu'on peut soumettre à confirmation : une suppression, ou une fusion dont la cible est connue. */
    private static List<DestructiveRequest> confirmable(List<DestructiveRequest> requests) {
        return requests.stream()
                .filter(r -> r.kind() == DestructiveRequest.Kind.DELETE || r.targetId() != null)
                .toList();
    }

    /** Une fusion sans cible reconnue ne peut pas être confirmée : on dit qu'il manque le projet visé. */
    private static String unresolvedNotice(List<DestructiveRequest> requests) {
        return say(requests.stream()
                .filter(r -> r.kind() == DestructiveRequest.Kind.MERGE_INTO && r.targetId() == null)
                .map(r -> "Je n'ai pas trouvé dans quel projet fusionner « " + r.title() + " »"
                        + (r.targetTitle() == null ? "" : " (« " + r.targetTitle() + " » m'est inconnu)")
                        + " : dis-moi son nom. Rien n'a été fusionné.")
                .toArray(String[]::new));
    }

    private static String say(String... parts) {
        return String.join(" ", Stream.of(parts).filter(p -> p != null && !p.isBlank()).toList());
    }

    // ── Confirmation (supprimer / fusionner) ─────────────────────────────────────────────────────────

    /** Confirmer exécute la première demande en attente, Annuler l'abandonne ; la suivante est ensuite proposée. */
    private ChatMessage confirm(long messageId, int optionIndex) {
        var question = openQuestion(messageId);
        var pending = read(question.getPending());
        if (optionIndex < 0 || optionIndex >= pending.options().size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Option invalide");
        }
        question.clearPending();

        var current = pending.requests().getFirst();
        var rest = pending.requests().subList(1, pending.requests().size());
        var changes = new ArrayList<Change>();
        var said = optionIndex == 0 ? run(current, changes) : cancelled(current);

        var next = rest.isEmpty() ? null : Clarification.confirmation(List.copyOf(rest));
        return chat.save(new ChatMessage(ChatMessage.Role.ASSISTANT, say(said, next == null ? "" : next.question()),
                write(changes), next == null ? null : write(next)));
    }

    private static String cancelled(DestructiveRequest request) {
        return switch (request.kind()) {
            case DELETE -> "D'accord, je garde « " + request.title() + " ».";
            case MERGE_INTO -> "D'accord, je ne fusionne pas « " + request.title() + " » dans « " + request.targetTitle() + " ».";
        };
    }

    /** Exécute la suppression / fusion (une seule transaction, celle de l'appelant) et retourne ce qui est dit. */
    private String run(DestructiveRequest request, List<Change> changes) {
        var source = topics.findById(request.topicId()).orElse(null);
        var target = request.targetId() == null ? null : topics.findById(request.targetId()).orElse(null);
        if (source == null || (request.kind() == DestructiveRequest.Kind.MERGE_INTO && target == null)) {
            return "« " + request.title() + " » n'existe plus (ou la cible a disparu) : je n'ai rien changé.";
        }
        var title = source.getTitle();
        if (request.kind() == DestructiveRequest.Kind.DELETE) {
            topicService.delete(source.getId());
            changes.add(new Change(null, title, Change.Kind.DELETED, "Projet et notes supprimés"));
            return "C'est fait : « " + title + " » est supprimé, avec ses notes.";
        }
        var result = topicService.merge(source.getId(), target.getId());
        var detail = "« " + title + " » fusionné : " + result.notesMoved() + (result.notesMoved() > 1 ? " notes déplacées" : " note déplacée")
                + (result.aliasesAdded().isEmpty() ? "" : " · alias ajoutés : " + String.join(", ", result.aliasesAdded()));
        changes.add(new Change(target.getId(), result.target().title(), Change.Kind.MERGED, detail));
        return "C'est fait : « " + title + " » est fusionné dans « " + result.target().title() + " ».";
    }

    private ChatMessage openQuestion(long messageId) {
        return chat.findById(messageId)
                .filter(m -> m.getPending() != null)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Aucune question en attente"));
    }

    private static final Set<String> YES = Set.of("oui", "confirme", "confirmer", "ok", "okay", "yes", "ouais", "go", "d accord",
            "vas y", "parfait", "exact", "bien sur", "tout a fait", "c est bon");
    private static final Set<String> NO = Set.of("non", "annule", "annuler", "no", "nope", "stop", "laisse tomber", "laisse",
            "surtout pas", "pas maintenant", "jamais");

    /** 0 = Confirmer, 1 = Annuler, -1 = autre chose (la phrase est alors traitée comme un nouveau message). */
    private static int matchConfirmation(String answer) {
        var normalized = Names.normalize(answer);
        if (normalized.isEmpty() || Names.wordCount(normalized) > 4) return -1;
        var first = normalized.split(" ")[0];
        if (NO.contains(normalized) || NO.contains(first)) return 1; // « non » l'emporte sur « oui … »
        return YES.contains(normalized) || YES.contains(first) ? 0 : -1;
    }

    // ── Clarification ────────────────────────────────────────────────────────────────────────────────

    /** Applique l'option choisie à la mention en suspens (passe 2 pour ce projet), puis pose la question suivante s'il en reste. */
    private ChatMessage answer(long messageId, int optionIndex) {
        if (tx.execute(_ -> read(openQuestion(messageId).getPending())).confirming()) {
            return tx.execute(_ -> confirm(messageId, optionIndex));
        }
        var chosen = tx.execute(_ -> choose(messageId, optionIndex));
        var mention = chosen.mention();
        var operation = pass2(mention.effectiveExcerpt(""), mention, chosen.created() ? null : chosen.topic());
        return tx.execute(_ -> finish(chosen, operation));
    }

    /** Étape 1 : valide la réponse, retient l'alias, crée le projet si « nouveau ». Pas d'appel LLM ici. */
    private Chosen choose(long messageId, int optionIndex) {
        var question = openQuestion(messageId);
        var clarification = read(question.getPending());
        if (optionIndex < 0 || optionIndex >= clarification.options().size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Option invalide");
        }
        if (clarification.mentions().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Aucune question en attente");
        }
        question.clearPending();

        var option = clarification.options().get(optionIndex);
        var existing = option.topicId() == null ? null : topics.findById(option.topicId()).orElse(null);
        var topic = existing != null ? existing : topics.save(new Topic(option.newTitle()));
        if (existing != null && !Names.key(clarification.mention()).isEmpty()
                && topic.names().map(Names::key).noneMatch(Names.key(clarification.mention())::equals)
                && Names.wordCount(clarification.mention()) <= 4) {
            topic.addAlias(clarification.mention().strip()); // la prochaine fois, plus besoin de demander
        }
        var mentions = clarification.mentions();
        return new Chosen(topic, existing == null, mentions.getFirst(), List.copyOf(mentions.subList(1, mentions.size())),
                clarification.requests());
    }

    /** Étape 2 : applique l'opération au projet choisi puis pose la question suivante s'il en reste. */
    private ChatMessage finish(Chosen chosen, Operation analysed) {
        var topic = topics.findById(chosen.topic().getId()).orElseThrow();
        var mention = chosen.mention();
        // Un projet tout juste créé par la réponse ne peut ni être supprimé ni fusionné : simple note.
        var operation = chosen.created() && analysed.destructive() ? Operation.note() : analysed;

        var fresh = new ArrayList<DestructiveRequest>();
        var changes = new ArrayList<Change>();
        if (operation.destructive()) {
            request(topic, operation, mention, knownTopics(), mention.effectiveExcerpt("")).ifPresent(fresh::add);
        } else {
            changes.add(apply(topic, operation, chosen.created(), mention, mention.effectiveExcerpt("")));
        }
        var queue = new ArrayList<>(chosen.requests());
        queue.addAll(confirmable(fresh));
        var lead = fresh.isEmpty() ? "C'est noté pour " + topic.getTitle() + "." : unresolvedNotice(fresh);

        var rest = chosen.rest();
        if (rest.isEmpty() && queue.isEmpty()) {
            var reply = fresh.isEmpty() ? "Parfait, c'est noté pour " + topic.getTitle() + "." : lead;
            return chat.save(new ChatMessage(ChatMessage.Role.ASSISTANT, reply, write(changes), null));
        }
        Clarification pending;
        if (rest.isEmpty()) {
            pending = Clarification.confirmation(queue);
        } else {
            var next = rest.getFirst();
            var resolution = TopicResolver.resolve(next.mention(), next.suggestedTopicId(), knownTopics());
            var candidates = resolution instanceof Resolution.Ambiguous(var _, var c) ? c : List.<Topic>of();
            pending = new Clarification(next.mention(), options(next.mention(), candidates, next, ""), rest, queue);
        }
        return chat.save(new ChatMessage(ChatMessage.Role.ASSISTANT, say(lead, pending.question()), write(changes), write(pending)));
    }

    private static List<Option> options(String mention, List<Topic> candidates, Mention source, String message) {
        var options = new ArrayList<>(candidates.stream().map(t -> new Option(t.getId(), t.getTitle(), null)).toList());
        var newTitle = Names.title(Names.key(mention).isEmpty() ? source.effectiveExcerpt(message) : mention);
        options.add(new Option(null, "Nouveau projet « " + newTitle + " »", newTitle));
        return options;
    }

    /** Index de l'option désignée par une réponse tapée, ou -1 si ce n'est pas une réponse à la question. */
    static int matchOption(String answer, Clarification clarification) {
        if (clarification.confirming()) return matchConfirmation(answer);
        var key = Names.key(answer);
        var options = clarification.options();
        if (key.startsWith("nouveau") || key.startsWith("nouvelle") || key.equals("aucun") || key.equals("new")) {
            return options.size() - 1;
        }
        int best = -1;
        double bestScore = TopicResolver.SURE;
        for (int i = 0; i < options.size(); i++) {
            var label = options.get(i).topicId() == null ? options.get(i).newTitle() : options.get(i).label();
            var score = Names.similarity(answer, label);
            if (score >= bestScore) {
                best = i;
                bestScore = score;
            }
        }
        return best;
    }

    private static String titles(List<Change> changes) {
        return String.join(", ", changes.stream().map(Change::title).toList());
    }

    private ChatMessageDto dto(ChatMessage m) {
        List<Change> changes = m.getChanges() == null ? List.of() : json.readValue(m.getChanges(), new TypeReference<>() { });
        var options = m.getPending() == null ? List.<Option>of() : read(m.getPending()).options();
        return new ChatMessageDto(m.getId(), m.getRole(), m.getContent(), changes, options, m.getCreatedAt());
    }

    private Clarification read(String pending) {
        return json.readValue(pending, Clarification.class);
    }

    private String write(Object value) {
        return value instanceof List<?> list && list.isEmpty() ? null : json.writeValueAsString(value);
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }
}
