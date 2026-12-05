package com.braindump.service;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Accès aux modèles : un modèle par rôle (choisi automatiquement parmi ceux installés, ou imposé et mémorisé), statut
 * d'Ollama (mis en cache) et appel à sortie JSON contrainte par schéma.
 */
@Service
public class LlmService {

    private static final Logger log = LoggerFactory.getLogger(LlmService.class);
    private static final long STATUS_TTL_MS = 10_000;

    public enum Role {
        TRIAGE,
        REFLECTION
    }

    /** Ollama injoignable, modèle absent, erreur HTTP : on réessaiera plus tard, rien n'est perdu. */
    public static class Unavailable extends RuntimeException {
        Unavailable(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** Réponse reçue mais illisible (hors schéma). */
    public static class InvalidOutput extends RuntimeException {
        InvalidOutput(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public record Models(
            boolean available, List<String> installed, String triage, String reflection, List<String> missing) {}

    private final ChatClient chat;
    private final OllamaApi ollama;
    private final ObjectMapper json;
    private final Map<Role, List<String>> preferred;
    private final Path settingsFile;
    private final int numCtx;
    private final Properties chosen = new Properties();

    /** Modèles dont Ollama a refusé le mode thinking : on ne le redemande plus jusqu'au redémarrage. */
    private final Set<String> withoutThinking = ConcurrentHashMap.newKeySet();

    private volatile List<String> installedCache;
    private volatile long installedAt;

    LlmService(
            ChatClient.Builder chat,
            OllamaApi ollama,
            ObjectMapper json,
            @Value("${braindump.models.triage}") List<String> triage,
            @Value("${braindump.models.reflection}") List<String> reflection,
            @Value("${braindump.home}") String home,
            @Value("${braindump.num-ctx:8192}") int numCtx) {
        this.chat = chat.build();
        this.ollama = ollama;
        this.json = json;
        this.preferred = Map.of(Role.TRIAGE, triage, Role.REFLECTION, reflection);
        this.settingsFile = Path.of(home, "settings.properties");
        this.numCtx = numCtx;

        if (Files.exists(settingsFile)) {
            try (InputStream in = Files.newInputStream(settingsFile)) {
                chosen.load(in);
            } catch (IOException e) {
                log.warn("Réglages illisibles ({}) : choix automatique des modèles", e.getMessage());
            }
        }
    }

    /** Appelle le modèle du rôle et désérialise sa réponse (contrainte par {@code schema}). */
    public <T> T call(Role role, String system, String user, String schema, Class<T> type) {
        var model = model(role)
                .orElseThrow(() -> new Unavailable("aucun modèle installé (ex. : ollama pull qwen2.5:7b)", null));

        // Réflexion : thinking demandé ; triage : explicitement coupé (un qwen3 réfléchirait sinon par défaut).
        // Un modèle sans thinking refuse l'option : on la retire et on s'en souvient.
        Boolean think = withoutThinking.contains(model) ? null : role == Role.REFLECTION;
        String content;
        try {
            content = send(model, system, user, schema, role, think);
        } catch (RuntimeException e) {
            if (think == null || !mentionsThinking(e)) {
                throw unavailable(e);
            }
            log.info("{} ne gère pas l'option thinking : appel sans", model);
            withoutThinking.add(model);
            try {
                content = send(model, system, user, schema, role, null);
            } catch (RuntimeException retry) {
                throw unavailable(retry);
            }
        }

        log.debug("Réponse {} : {}", role, content);
        if (content == null || content.isBlank()) {
            throw new InvalidOutput("réponse vide de " + model, null);
        }

        try {
            return json.readValue(content, type);
        } catch (JacksonException e) {
            throw new InvalidOutput("réponse illisible de " + model + " : " + e.getOriginalMessage(), e);
        }
    }

    private String send(String model, String system, String user, String schema, Role role, Boolean think) {
        var options = OllamaChatOptions.builder()
                .model(model)
                .temperature(role == Role.TRIAGE ? 0.0 : 0.2)
                .numCtx(numCtx)
                .keepAlive("1h")
                .outputSchema(schema);
        if (Boolean.TRUE.equals(think)) {
            options.enableThinking();
        }
        if (Boolean.FALSE.equals(think)) {
            options.disableThinking();
        }

        log.info("Appel {} ({}, {} car.)", role, model, system.length() + user.length());
        // Messages déjà rendus : le texte de l'utilisateur peut contenir des accolades, aucun gabarit ne doit le
        // relire.
        return chat.prompt()
                .messages(new SystemMessage(system), new UserMessage(user))
                .options(options)
                .call()
                .content();
    }

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEEE yyyy-MM-dd", Locale.CANADA_FRENCH);

    /** « mercredi 2026-12-03 14:05 » */
    public static String now(LocalDateTime now) {
        return DAY.format(now) + " " + now.toLocalTime().withSecond(0).withNano(0);
    }

    /** Les 14 prochains jours, un par ligne : les petits modèles convertissent mal « vendredi » sans aide. */
    public static String calendar(LocalDate today) {
        return IntStream.range(0, 14)
                .mapToObj(i -> dayLabel(i) + DAY.format(today.plusDays(i)))
                .collect(Collectors.joining("\n"));
    }

    private static String dayLabel(int daysFromToday) {
        return switch (daysFromToday) {
            case 0 -> "aujourd'hui = ";
            case 1 -> "demain = ";
            default -> "";
        };
    }

    /** Charge un prompt de {@code resources/prompts/} et remplace ses {@code {variables}}. */
    public static String prompt(String name, Map<String, Object> values) {
        try (var in = LlmService.class.getResourceAsStream("/prompts/" + name + ".st")) {
            var text = new String(Objects.requireNonNull(in, name).readAllBytes(), StandardCharsets.UTF_8);
            for (var entry : values.entrySet()) {
                text = text.replace("{" + entry.getKey() + "}", String.valueOf(entry.getValue()));
            }
            return text;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public Optional<String> model(Role role) {
        return Optional.ofNullable(role == Role.TRIAGE ? models().triage() : models().reflection());
    }

    /** Modèles installés et choix par rôle. {@code missing} : modèle imposé ou conseillé qui n'est pas installé. */
    public Models models() {
        var installed = installed();
        if (installed == null) {
            return new Models(false, List.of(), chosen(Role.TRIAGE), chosen(Role.REFLECTION), List.of());
        }

        var missing = new ArrayList<String>();
        var firstInstalled = installed.isEmpty() ? null : installed.getFirst();
        var triage = pick(Role.TRIAGE, installed, missing).orElse(firstInstalled);
        var reflection = pick(Role.REFLECTION, installed, missing).orElse(triage);
        return new Models(true, installed, triage, reflection, List.copyOf(missing));
    }

    private Optional<String> pick(Role role, List<String> installed, List<String> missing) {
        var forced = chosen(role);
        if (forced != null) {
            if (!installed.contains(forced)) {
                missing.add(forced);
            }
            return Optional.of(forced);
        }

        var candidates = preferred.get(role);
        var found = candidates.stream().filter(installed::contains).findFirst();
        if (found.isEmpty() && !candidates.isEmpty()) {
            missing.add(candidates.getFirst());
        }
        return found;
    }

    /** Impose un modèle pour un rôle ({@code null} ou vide = choix automatique) ; mémorisé entre les redémarrages. */
    public synchronized Models choose(Role role, String model) {
        var key = role.name().toLowerCase();
        if (model == null || model.isBlank()) {
            chosen.remove(key);
        } else {
            chosen.setProperty(key, model.strip());
        }

        try {
            Files.createDirectories(settingsFile.getParent());
        } catch (IOException e) {
            log.warn("Dossier de réglages inaccessible : {}", e.getMessage());
        }

        try (OutputStream out = Files.newOutputStream(settingsFile)) {
            chosen.store(out, "Brain Dump : modèles imposés par rôle");
        } catch (IOException e) {
            log.warn("Choix du modèle non mémorisé : {}", e.getMessage());
        }

        return models();
    }

    private String chosen(Role role) {
        return chosen.getProperty(role.name().toLowerCase());
    }

    /** Liste des modèles installés, ou null si Ollama ne répond pas. Mise en cache 10 s. */
    private List<String> installed() {
        if (System.currentTimeMillis() - installedAt < STATUS_TTL_MS) {
            return installedCache;
        }

        List<String> result;
        try {
            var tags = ollama.listModels();
            if (tags == null || tags.models() == null) {
                result = List.of();
            } else {
                result = tags.models().stream()
                        .map(OllamaApi.Model::name)
                        .filter(name -> !name.contains("embed"))
                        .toList();
            }
        } catch (RuntimeException e) {
            result = null;
        }

        installedCache = result;
        installedAt = System.currentTimeMillis();
        return result;
    }

    private static boolean mentionsThinking(Throwable error) {
        for (var e = error; e != null; e = e.getCause() == e ? null : e.getCause()) {
            if (e.getMessage() != null && e.getMessage().toLowerCase().contains("think")) {
                return true;
            }
        }
        return false;
    }

    private static Unavailable unavailable(RuntimeException e) {
        var reason = Optional.ofNullable(e.getMessage()).orElse(e.getClass().getSimpleName());
        return new Unavailable("Ollama : " + reason, e);
    }
}
