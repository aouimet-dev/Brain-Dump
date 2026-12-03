package com.agenda.assistant;

import com.agenda.assistant.Clarification.Option;
import com.agenda.assistant.Interpretation.Action;
import com.agenda.assistant.TopicResolver.Resolution;
import com.agenda.llm.LlmUnavailableException;
import com.agenda.llm.OllamaClient;
import com.agenda.llm.OllamaClient.Message;
import com.agenda.planning.DashboardService;
import com.agenda.planning.PriorityEngine;
import com.agenda.topic.Note;
import com.agenda.topic.NoteRepository;
import com.agenda.topic.Topic;
import com.agenda.topic.TopicRepository;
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
import java.util.List;
import java.util.stream.Stream;

/**
 * L'agent : comprend un message en langage naturel, valide contre la base de quel(s) projet(s) il s'agit
 * (existant, nouveau ou à clarifier), applique les changements et répond.
 *
 * <p>L'appel au LLM (lent) se fait hors transaction ; lecture et écriture sont chacune dans leur transaction.
 */
@Service
public class AssistantService {

    private static final Logger log = LoggerFactory.getLogger(AssistantService.class);
    private static final int RECENT_DONE = 10;

    private final OllamaClient ollama;
    private final TopicRepository topics;
    private final NoteRepository notes;
    private final ChatMessageRepository chat;
    private final DashboardService dashboard;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final JsonNode schema;

    AssistantService(OllamaClient ollama, TopicRepository topics, NoteRepository notes, ChatMessageRepository chat,
                     DashboardService dashboard, ObjectMapper json, PlatformTransactionManager txManager, Clock clock) {
        this.ollama = ollama;
        this.topics = topics;
        this.notes = notes;
        this.chat = chat;
        this.dashboard = dashboard;
        this.json = json;
        this.tx = new TransactionTemplate(txManager);
        this.clock = clock;
        this.schema = json.readTree(Interpretation.SCHEMA);
    }

    private record Context(List<Topic> topics, List<PriorityEngine.Ranked> ranked, List<Message> history,
                           ChatMessage openQuestion) { }

    public List<ChatMessageDto> history(int limit) {
        return tx.execute(_ -> chat.findByOrderByIdDesc(Limit.of(limit)).reversed().stream().map(this::dto).toList());
    }

    public AssistantTurn send(String content) {
        var text = content.strip();
        var context = tx.execute(_ -> loadContext());

        // Réponse tapée à une question en suspens (« big data », « nouveau ») : on tranche sans LLM.
        if (context.openQuestion() != null) {
            var clarification = read(context.openQuestion().getPending());
            var choice = matchOption(text, clarification);
            if (choice >= 0) {
                var user = tx.execute(_ -> chat.save(new ChatMessage(ChatMessage.Role.USER, text, null, null)));
                var reply = tx.execute(_ -> answer(context.openQuestion().getId(), choice));
                return new AssistantTurn(List.of(dto(user), dto(reply)), dashboard.dashboard());
            }
        }

        var user = tx.execute(_ -> {
            if (context.openQuestion() != null) chat.findById(context.openQuestion().getId()).ifPresent(ChatMessage::clearPending);
            return chat.save(new ChatMessage(ChatMessage.Role.USER, text, null, null));
        });

        Interpretation interpretation;
        try {
            var prompt = PromptBuilder.build(text, context.topics(), context.ranked(), context.history(), now());
            interpretation = ollama.chat(prompt, schema, Interpretation.class);
        } catch (LlmUnavailableException e) {
            log.warn("{} : mode hors-ligne", e.getMessage());
            interpretation = OfflineInterpreter.interpret(text, context.topics());
        }

        var finalInterpretation = interpretation;
        var reply = tx.execute(_ -> execute(text, finalInterpretation));
        return new AssistantTurn(List.of(dto(user), dto(reply)), dashboard.dashboard());
    }

    /** L'utilisateur a choisi une option de clarification (bouton). */
    public AssistantTurn clarify(long messageId, int option) {
        var reply = tx.execute(_ -> answer(messageId, option));
        return new AssistantTurn(List.of(dto(reply)), dashboard.dashboard());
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

    private ChatMessage execute(String message, Interpretation interpretation) {
        var known = knownTopics();
        var changes = new ArrayList<Change>();
        var unsure = new ArrayList<Action>();
        Resolution.Ambiguous firstDoubt = null;
        var touched = new HashSet<Long>();

        for (var action : interpretation.actions()) {
            switch (TopicResolver.resolve(action.project(), action.topicId(), known)) {
                case Resolution.Existing(var topic, var viaAlias) -> {
                    if (!touched.add(topic.getId())) continue; // une seule action par projet
                    if (topic.getState() == TopicState.DONE && action.parsedKind() == Interpretation.Kind.COMPLETE) continue;
                    if (viaAlias) topic.addAlias(action.project().strip());
                    changes.add(apply(topic, action, false, message));
                }
                case Resolution.Create(var title) -> changes.add(create(title, action, message, known, touched));
                case Resolution.Ambiguous(var _, var candidates) when candidates.isEmpty() ->
                        // Tout premier projet, sans nom explicite : on le nomme d'après le message.
                        changes.add(create(Names.title(excerpt(action, message)), action, message, known, touched));
                case Resolution.Ambiguous doubt -> {
                    unsure.add(action);
                    if (firstDoubt == null) firstDoubt = doubt;
                }
            }
        }

        if (firstDoubt == null) {
            var reply = interpretation.reply().isBlank() ? "C'est noté." : interpretation.reply();
            return chat.save(new ChatMessage(ChatMessage.Role.ASSISTANT, reply, write(changes), null));
        }
        var pending = new Clarification(firstDoubt.mention(),
                options(firstDoubt.mention(), firstDoubt.candidates(), unsure.getFirst(), message), unsure);
        var prefix = changes.isEmpty() ? "" : "J'ai mis à jour " + titles(changes) + ". ";
        return chat.save(new ChatMessage(ChatMessage.Role.ASSISTANT, prefix + pending.question(), write(changes), write(pending)));
    }

    private Change create(String title, Action action, String message, List<Topic> known, HashSet<Long> touched) {
        var topic = topics.save(new Topic(title));
        known.add(topic);
        touched.add(topic.getId());
        return apply(topic, action, true, message);
    }

    /** Applique l'option choisie à l'action en suspens, puis pose la question suivante s'il en reste. */
    private ChatMessage answer(long messageId, int optionIndex) {
        var question = chat.findById(messageId)
                .filter(m -> m.getPending() != null)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Aucune question en attente"));
        var clarification = read(question.getPending());
        if (optionIndex < 0 || optionIndex >= clarification.options().size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Option invalide");
        }
        question.clearPending();

        var option = clarification.options().get(optionIndex);
        var action = clarification.actions().getFirst();
        var existing = option.topicId() == null ? null : topics.findById(option.topicId()).orElse(null);
        var topic = existing != null ? existing : topics.save(new Topic(option.newTitle()));
        if (existing != null && !Names.key(clarification.mention()).isEmpty()
                && topic.names().map(Names::key).noneMatch(Names.key(clarification.mention())::equals)
                && Names.wordCount(clarification.mention()) <= 4) {
            topic.addAlias(clarification.mention().strip()); // la prochaine fois, plus besoin de demander
        }
        var change = apply(topic, action, existing == null, action.excerpt());

        var rest = clarification.actions().subList(1, clarification.actions().size());
        if (rest.isEmpty()) {
            return chat.save(new ChatMessage(ChatMessage.Role.ASSISTANT,
                    "Parfait, c'est noté pour " + topic.getTitle() + ".", write(List.of(change)), null));
        }
        var next = rest.getFirst();
        var resolution = TopicResolver.resolve(next.project(), next.topicId(), knownTopics());
        var candidates = resolution instanceof Resolution.Ambiguous(var _, var c) ? c : List.<Topic>of();
        var pending = new Clarification(next.project(), options(next.project(), candidates, next, next.excerpt()), List.copyOf(rest));
        return chat.save(new ChatMessage(ChatMessage.Role.ASSISTANT,
                "C'est noté pour " + topic.getTitle() + ". " + pending.question(), write(List.of(change)), write(pending)));
    }

    private Change apply(Topic topic, Action action, boolean created, String message) {
        var change = TopicUpdater.apply(topic, action, created, now());
        notes.save(new Note(topic.getId(), excerpt(action, message)));
        return change;
    }

    private static List<Option> options(String mention, List<Topic> candidates, Action action, String message) {
        var options = new ArrayList<>(candidates.stream().map(t -> new Option(t.getId(), t.getTitle(), null)).toList());
        var newTitle = Names.title(Names.key(mention).isEmpty() ? excerpt(action, message) : mention);
        options.add(new Option(null, "Nouveau projet « " + newTitle + " »", newTitle));
        return options;
    }

    /** Index de l'option désignée par une réponse tapée, ou -1 si ce n'est pas une réponse à la question. */
    static int matchOption(String answer, Clarification clarification) {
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

    private static String excerpt(Action action, String message) {
        return action.excerpt() == null || action.excerpt().isBlank() ? message : action.excerpt().strip();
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
