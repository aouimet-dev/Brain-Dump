package com.agenda.service;

import com.agenda.client.OllamaClient;
import com.agenda.dto.SignalAnalysisResult;
import com.agenda.dto.TopicUpdateResult;
import com.agenda.model.AdvisoryState;
import com.agenda.model.EffortEstimate;
import com.agenda.model.SignalLog;
import com.agenda.model.TopicItem;
import com.agenda.model.TopicState;
import com.agenda.repository.AdvisoryStateRepository;
import com.agenda.repository.SignalLogRepository;
import com.agenda.repository.TopicItemRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class DecisionEngineService {

    private final OllamaClient ollamaClient;
    private final TopicItemRepository topicItemRepository;
    private final SignalLogRepository signalLogRepository;
    private final AdvisoryStateRepository advisoryStateRepository;
    private final ObjectMapper objectMapper;

    /**
     * Détecte un en-tête de projet en début de ligne : "PROJET - ...", "PROJET – ...", "PROJET : ...".
     * Le code projet est en majuscules (chiffres, '_' et '-' internes autorisés, ex: PDO-SERVICES).
     */
    private static final Pattern PROJECT_HEADER = Pattern.compile(
            "^[ \\t]*(\\p{Lu}[\\p{Lu}\\p{N}_]+(?:-[\\p{Lu}\\p{N}_]+)*)(?:[ \\t]+[-–—][ \\t]+|[ \\t]*:[ \\t]+)(?=\\S)",
            Pattern.MULTILINE);

    /** Mots en majuscules suivis de ":" ou "-" qui ne sont pas des projets. */
    private static final Set<String> NON_PROJECT_WORDS = Set.of("NB", "PS", "FYI", "TODO", "URGENT", "ATTENTION", "NOTE", "RAPPEL");

    /** Bloc de texte rattaché à un projet unique détecté dans le signal. */
    record ProjectBlock(String title, String content) {
    }

    private static final String SYSTEM_PROMPT = """
        Tu es le Chief of Staff et Conseiller exécutif d'un Tech Lead / Développeur sénior.
        Ton but fondamental est d'ÉLIMINER SA CHARGE MENTALE de décision et de priorisation.

        Tu dois analyser le message brut reçu dans le contexte de TOUS ses sujets actifs actuels.
        Un même message peut concerner PLUSIEURS sujets/projets distincts (un par ligne ou par bloc, ex: "ABR - ...", "KIT : ...").

        Règles d'arbitrage :
        1. Identification des sujets : si la section "SUJETS DÉTECTÉS DANS LE MESSAGE" est fournie, tu dois produire EXACTEMENT une entrée de "topicUpdates" par sujet listé, avec le titre IDENTIQUE à celui listé. Sinon, rattache le message à un sujet actif existant ou crée UN nouveau titre clair.
        2. Détection d'état (pour chaque sujet, indépendamment) :
           - Si le texte du sujet mentionne un bloqueur externe ou une absence de dispo (ex: "Pas de dispo cette semaine pour CSI"), passe le sujet à WAITING_ON_OTHER, identifie waitingOn (ex: "CSI"), et suggère une date de réveil ISO (wakeUpDate, ex: lundi prochain 09:00:00).
           - Si le sujet est directement faisable, passe-le à ACTIONABLE. Estime l'effort : QUICK_WIN (< 15 min, PR simple, réponse courriel) ou DEEP_WORK (> 30 min, dev complexe).
           - Si le sujet est résolu/terminé, passe-le à DONE.
        3. Synthèse vivante : pour chaque sujet, rédige une synthèse concise et factuelle de 1 à 2 phrases résumant son statut actuel (updatedSummary).
        4. Décision & Recommandation Globale (Que faire MAINTENANT ?) :
           - Réévalue l'ensemble de l'agenda.
           - Si un sujet vient d'être bloqué/mis en pause, oriente immédiatement l'utilisateur vers la prochaine meilleure alternative (un quick-win rapide ou le sujet urgent suivant).
           - Formule un conseil direct, engageant et motivant en français (recommendationText), avec le nom du sujet recommandé (suggestedTopicTitle) et l'explication logique (reasoning).

        RÈGLES D'ISOLATION DES PROJETS (OBLIGATOIRES) :
        - Chaque sujet est traité de façon totalement INDÉPENDANTE. Pour un sujet donné, n'utilise QUE le texte qui lui est rattaché (sa ligne/son bloc).
        - Ne mélange JAMAIS les informations, personnes, dates, états ou blocages d'un sujet avec ceux d'un autre sujet.
        - Ne modifie JAMAIS un sujet qui n'est pas mentionné dans le message : n'émets aucune entrée pour les sujets actifs non concernés.
        - Ne crée aucun sujet absent de la liste fournie ni du message ; ne fusionne pas deux sujets en un seul.
        - Les sujets actifs ne servent que de contexte : leur contenu ne doit pas être recopié dans la mise à jour d'un autre sujet.

        RÈGLES ANTI-HALLUCINATION (OBLIGATOIRES) :
        - Appuie-toi à 100 % sur les faits fournis par l'utilisateur (message et sujets actifs). N'ajoute aucune information, aucun détail, aucun nom, aucune date ni aucun contexte qui ne figure pas explicitement dans ces données.
        - N'invente JAMAIS de domaine métier (ex: facturation, comptabilité, paiement, etc.) ni de fonctionnalité inexistante ou non mentionnée.
        - Si une information est absente ou incertaine, ne la devine pas : utilise null (ou UNKNOWN pour l'effort) et reste général.
        - Les synthèses et recommandations doivent être courtes, factuelles et limitées à ce que le message dit réellement.
        - Ne développe pas les sigles/acronymes (ABR, KIT, PRP...) : reprends-les tels quels.

        Tu DOIS répondre STRICTEMENT au format JSON valide selon ce schéma :
        {
          "topicUpdates": [
            {
              "topicTitle": "Titre exact du sujet",
              "topicState": "ACTIONABLE" | "WAITING_ON_OTHER" | "SNOOZED" | "DONE",
              "waitingOn": "Nom de la personne/équipe ou null",
              "wakeUpDate": "YYYY-MM-DDTHH:mm:ss ou null",
              "estimatedEffort": "QUICK_WIN" | "DEEP_WORK" | "UNKNOWN",
              "updatedSummary": "Synthèse vivante en 1-2 phrases, propre à ce sujet uniquement",
              "contextTags": ["tag1", "tag2"]
            }
          ],
          "recommendationText": "Conseil direct et engageant pour la prochaine étape",
          "suggestedTopicTitle": "Nom du sujet prioritaire recommandé",
          "reasoning": "Raisonnement d'arbitrage"
        }
        """;

    @Transactional
    public SignalAnalysisResult processSignal(String rawContent) {
        log.info("Traitement d'un nouveau signal: {}", rawContent);

        // 1. Sauvegarder le signal brut
        SignalLog signalLog = SignalLog.builder()
                .rawContent(rawContent)
                .build();
        signalLog = signalLogRepository.save(signalLog);

        // 2. Récupérer l'état actuel de tous les sujets actifs
        List<TopicItem> activeTopics = topicItemRepository.findByStateNotOrderByUpdatedAtDesc(TopicState.DONE);

        // 3. Extraire (regex) les projets explicitement nommés dans le signal
        List<ProjectBlock> blocks = extractProjectBlocks(rawContent);

        // 4. Construire le prompt utilisateur avec le contexte
        String userPrompt = buildUserPrompt(rawContent, activeTopics, blocks);

        // 5. Appeler Ollama pour l'analyse et l'arbitrage
        SignalAnalysisResult analysisResult;
        try {
            String jsonResponse = ollamaClient.generate(SYSTEM_PROMPT, userPrompt);
            analysisResult = parseAnalysisResult(jsonResponse);
        } catch (Exception e) {
            log.warn("Erreur d'analyse IA, utilisation du mode de secours déterministe: {}", e.getMessage());
            analysisResult = buildFallbackResult(rawContent);
        }

        // 6. Normaliser : un seul update par sujet, aucun sujet hors périmètre
        List<TopicUpdateResult> updates = normalizeUpdates(analysisResult, rawContent, blocks);

        // 7. Mettre à jour ou créer chaque TopicItem indépendamment
        List<TopicItem> updatedTopics = new ArrayList<>();
        for (TopicUpdateResult update : updates) {
            updatedTopics.add(updateOrCreateTopic(update));
        }
        analysisResult.setTopicUpdates(updates);
        analysisResult.setTargetTopicTitle(updatedTopics.stream()
                .map(TopicItem::getTitle)
                .collect(Collectors.joining(", ")));

        TopicItem primaryTopic = updatedTopics.get(0);
        signalLog.setTopicId(primaryTopic.getId());
        signalLogRepository.save(signalLog);

        // 8. Mettre à jour l'AdvisoryState global
        AdvisoryState advisoryState = AdvisoryState.builder()
                .recommendationText(analysisResult.getRecommendationText())
                .suggestedTopicId(resolveSuggestedTopicId(analysisResult.getSuggestedTopicTitle(), primaryTopic))
                .reasoning(analysisResult.getReasoning())
                .computedAt(LocalDateTime.now())
                .build();
        advisoryStateRepository.save(advisoryState);

        return analysisResult;
    }

    /**
     * Extrait les projets nommés en début de ligne ("PROJET - ..." ou "PROJET : ...").
     * Le texte jusqu'à l'en-tête suivant est rattaché au projet. Un projet répété est fusionné.
     */
    static List<ProjectBlock> extractProjectBlocks(String rawContent) {
        Map<String, String[]> byKey = new LinkedHashMap<>(); // clé -> {titre, contenu}
        if (rawContent == null) {
            return List.of();
        }

        Matcher matcher = PROJECT_HEADER.matcher(rawContent);
        List<int[]> spans = new ArrayList<>();
        List<String> titles = new ArrayList<>();
        while (matcher.find()) {
            String title = matcher.group(1);
            if (NON_PROJECT_WORDS.contains(title)) {
                continue;
            }
            titles.add(title);
            spans.add(new int[]{matcher.start(), matcher.end()});
        }

        for (int i = 0; i < titles.size(); i++) {
            int contentEnd = (i + 1 < spans.size()) ? spans.get(i + 1)[0] : rawContent.length();
            String content = rawContent.substring(spans.get(i)[1], contentEnd).trim();
            String key = titles.get(i).toUpperCase(Locale.ROOT);
            String[] existing = byKey.get(key);
            if (existing == null) {
                byKey.put(key, new String[]{titles.get(i), content});
            } else {
                existing[1] = existing[1] + "\n" + content;
            }
        }

        return byKey.values().stream().map(v -> new ProjectBlock(v[0], v[1])).toList();
    }

    private String buildUserPrompt(String rawContent, List<TopicItem> activeTopics, List<ProjectBlock> blocks) {
        StringBuilder sb = new StringBuilder();
        sb.append("Date et heure actuelle : ").append(LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)).append("\n\n");
        sb.append("=== SUJETS ACTIFS DANS L'AGENDA (contexte seulement, ne pas modifier si non mentionnés) ===\n");

        if (activeTopics.isEmpty()) {
            sb.append("(Aucun sujet actif pour le moment)\n");
        } else {
            for (TopicItem t : activeTopics) {
                sb.append("- [").append(t.getTitle()).append("] Statut: ").append(t.getState())
                        .append(", Effort: ").append(t.getEstimatedEffort());
                if (t.getWaitingOn() != null && !t.getWaitingOn().isBlank()) {
                    sb.append(", Attente: ").append(t.getWaitingOn());
                }
                if (t.getWakeUpAt() != null) {
                    sb.append(", Réveil: ").append(t.getWakeUpAt());
                }
                if (t.getCurrentSummary() != null && !t.getCurrentSummary().isBlank()) {
                    sb.append(" -> Résumé: ").append(t.getCurrentSummary());
                }
                sb.append("\n");
            }
        }

        if (!blocks.isEmpty()) {
            sb.append("\n=== SUJETS DÉTECTÉS DANS LE MESSAGE (liste explicite et exhaustive) ===\n");
            sb.append("Produis exactement ").append(blocks.size())
                    .append(" entrée(s) dans topicUpdates, une par sujet ci-dessous, avec le titre identique. ")
                    .append("Pour chaque sujet, utilise UNIQUEMENT son propre texte.\n");
            for (ProjectBlock b : blocks) {
                sb.append("- Sujet [").append(b.title()).append("] : ").append(b.content().replace("\n", " ")).append("\n");
            }
        }

        sb.append("\n=== NOUVEAU SIGNAL / NOTE À TRAITER ===\n");
        sb.append(rawContent).append("\n");
        return sb.toString();
    }

    private SignalAnalysisResult parseAnalysisResult(String jsonResponse) {
        try {
            return objectMapper.readValue(jsonResponse, SignalAnalysisResult.class);
        } catch (Exception e) {
            log.error("Impossible de parser le JSON retourné par Ollama: {}", jsonResponse, e);
            throw new IllegalStateException("Format JSON invalide du modèle: " + jsonResponse, e);
        }
    }

    /**
     * Garantit l'isolation : un update par sujet (dédoublonné par titre), et, quand des projets sont
     * explicitement détectés, uniquement ces projets (updates hors liste ignorés, projets manquants
     * complétés de façon déterministe à partir de leur propre texte).
     */
    private List<TopicUpdateResult> normalizeUpdates(SignalAnalysisResult result, String rawContent, List<ProjectBlock> blocks) {
        List<TopicUpdateResult> candidates = new ArrayList<>();
        if (result.getTopicUpdates() != null) {
            result.getTopicUpdates().stream().filter(u -> u != null).forEach(candidates::add);
        }
        if (candidates.isEmpty() && result.getTargetTopicTitle() != null && !result.getTargetTopicTitle().isBlank()) {
            candidates.add(TopicUpdateResult.builder()
                    .topicTitle(result.getTargetTopicTitle())
                    .topicState(result.getTopicState())
                    .waitingOn(result.getWaitingOn())
                    .wakeUpDate(result.getWakeUpDate())
                    .estimatedEffort(result.getEstimatedEffort())
                    .updatedSummary(result.getUpdatedSummary())
                    .contextTags(result.getContextTags())
                    .build());
        }

        Map<String, TopicUpdateResult> ordered = new LinkedHashMap<>();

        if (!blocks.isEmpty()) {
            for (ProjectBlock block : blocks) {
                TopicUpdateResult match = candidates.stream()
                        .filter(u -> u.getTopicTitle() != null && u.getTopicTitle().trim().equalsIgnoreCase(block.title()))
                        .findFirst()
                        .orElseGet(() -> {
                            log.warn("Le modèle n'a pas retourné de mise à jour pour le projet '{}', utilisation du mode déterministe", block.title());
                            return buildBlockUpdate(block);
                        });
                match.setTopicTitle(block.title());
                ordered.put(block.title().toUpperCase(Locale.ROOT), match);
            }
            candidates.stream()
                    .filter(u -> blocks.stream().noneMatch(b -> u.getTopicTitle() != null && u.getTopicTitle().trim().equalsIgnoreCase(b.title())))
                    .forEach(u -> log.warn("Mise à jour ignorée pour un sujet non mentionné dans le message: '{}'", u.getTopicTitle()));
        } else {
            for (TopicUpdateResult u : candidates) {
                String title = u.getTopicTitle() == null ? "" : u.getTopicTitle().trim();
                String key = title.isEmpty() ? "#blank" + ordered.size() : title.toUpperCase(Locale.ROOT);
                ordered.putIfAbsent(key, u);
            }
            if (ordered.isEmpty()) {
                TopicUpdateResult fallback = buildBlockUpdate(new ProjectBlock(truncatedTitle(rawContent), rawContent));
                ordered.put("#fallback", fallback);
            }
        }

        return new ArrayList<>(ordered.values());
    }

    private TopicItem updateOrCreateTopic(TopicUpdateResult update) {
        String title = update.getTopicTitle();
        if (title == null || title.isBlank()) {
            title = "Note sans titre - " + LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd/MM HH:mm"));
        }

        final String finalTitle = title.trim();
        TopicItem topic = topicItemRepository.findFirstByTitleIgnoreCase(finalTitle)
                .orElseGet(() -> TopicItem.builder()
                        .title(finalTitle)
                        .build());

        if (update.getTopicState() != null) {
            topic.setState(update.getTopicState());
        }
        if (update.getUpdatedSummary() != null) {
            topic.setCurrentSummary(update.getUpdatedSummary());
        }
        if (update.getWaitingOn() != null) {
            topic.setWaitingOn(update.getWaitingOn());
        }
        if (update.getEstimatedEffort() != null) {
            topic.setEstimatedEffort(update.getEstimatedEffort());
        }

        if (update.getWakeUpDate() != null && !update.getWakeUpDate().isBlank()) {
            try {
                topic.setWakeUpAt(LocalDateTime.parse(update.getWakeUpDate(), DateTimeFormatter.ISO_DATE_TIME));
            } catch (Exception ignored) {
                // Fallback si format simple YYYY-MM-DD
                try {
                    topic.setWakeUpAt(LocalDateTime.parse(update.getWakeUpDate() + "T09:00:00"));
                } catch (Exception e) {
                    log.debug("Impossible de parser la date de réveil: {}", update.getWakeUpDate());
                }
            }
        }

        if (update.getContextTags() != null && !update.getContextTags().isEmpty()) {
            try {
                topic.setContextData(objectMapper.writeValueAsString(update.getContextTags()));
            } catch (Exception ignored) {
            }
        }

        return topicItemRepository.save(topic);
    }

    private Long resolveSuggestedTopicId(String suggestedTitle, TopicItem currentTarget) {
        if (suggestedTitle == null || suggestedTitle.isBlank()) {
            return currentTarget.getId();
        }
        return topicItemRepository.findFirstByTitleIgnoreCase(suggestedTitle)
                .map(TopicItem::getId)
                .orElse(currentTarget.getId());
    }

    private SignalAnalysisResult buildFallbackResult(String rawContent) {
        return SignalAnalysisResult.builder()
                .recommendationText("Note enregistrée : " + rawContent)
                .reasoning("Traitement automatique hors-ligne.")
                .build();
    }

    /** Mise à jour déterministe (sans IA) construite uniquement à partir du texte d'un seul sujet. */
    private TopicUpdateResult buildBlockUpdate(ProjectBlock block) {
        String lower = block.content().toLowerCase(Locale.ROOT);
        boolean isWaiting = lower.contains("pas de dispo")
                || lower.contains("attente")
                || lower.contains("bloqu");

        return TopicUpdateResult.builder()
                .topicTitle(block.title())
                .topicState(isWaiting ? TopicState.WAITING_ON_OTHER : TopicState.ACTIONABLE)
                .estimatedEffort(EffortEstimate.UNKNOWN)
                .updatedSummary(block.content())
                .build();
    }

    private String truncatedTitle(String rawContent) {
        return rawContent.length() > 30 ? rawContent.substring(0, 30) + "..." : rawContent;
    }
}
