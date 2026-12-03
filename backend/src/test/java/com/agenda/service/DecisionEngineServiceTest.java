package com.agenda.service;

import com.agenda.client.OllamaClient;
import com.agenda.dto.SignalAnalysisResult;
import com.agenda.model.AdvisoryState;
import com.agenda.model.EffortEstimate;
import com.agenda.model.TopicItem;
import com.agenda.model.TopicState;
import com.agenda.repository.AdvisoryStateRepository;
import com.agenda.repository.SignalLogRepository;
import com.agenda.repository.TopicItemRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@SpringBootTest
class DecisionEngineServiceTest {

    @Autowired
    private DecisionEngineService decisionEngineService;

    @Autowired
    private TopicItemRepository topicItemRepository;

    @Autowired
    private AdvisoryStateRepository advisoryStateRepository;

    @Autowired
    private SignalLogRepository signalLogRepository;

    @MockitoBean
    private OllamaClient ollamaClient;

    @BeforeEach
    void setup() {
        signalLogRepository.deleteAll();
        topicItemRepository.deleteAll();
        advisoryStateRepository.deleteAll();
    }

    @Test
    void testProcessSignalWithWaitingBlockerAndPivotRecommendation() {
        TopicItem cds = topicItemRepository.save(TopicItem.builder()
                .title("CDS")
                .state(TopicState.ACTIONABLE)
                .currentSummary("URGENT")
                .estimatedEffort(EffortEstimate.DEEP_WORK)
                .build());

        String mockedJsonResponse = """
            {
              "topicUpdates": [
                {
                  "topicTitle": "BIG",
                  "topicState": "WAITING_ON_OTHER",
                  "waitingOn": "CSI",
                  "wakeUpDate": "2026-12-08T09:00:00",
                  "estimatedEffort": "UNKNOWN",
                  "updatedSummary": "En pause : aucune disponibilité de CSI cette semaine.",
                  "contextTags": ["qualif", "csi", "blocking"],
                  "extraField": "ignoredSafely"
                }
              ],
              "recommendationText": "BIG est en pause. Ta priorité immédiate devient CDS.",
              "suggestedTopicTitle": "CDS",
              "reasoning": "BIG ne peut plus avancer cette semaine."
            }
            """;

        when(ollamaClient.generate(anyString(), anyString())).thenReturn(mockedJsonResponse);

        SignalAnalysisResult result = decisionEngineService.processSignal("Pas de dispo cette semaine pour CSI sur BIG");

        assertThat(result.getTargetTopicTitle()).isEqualTo("BIG");
        assertThat(result.getTopicUpdates()).hasSize(1);
        assertThat(result.getTopicUpdates().get(0).getTopicState()).isEqualTo(TopicState.WAITING_ON_OTHER);
        assertThat(result.getSuggestedTopicTitle()).isEqualTo("CDS");

        Optional<TopicItem> bigInDb = topicItemRepository.findFirstByTitleIgnoreCase("BIG");
        assertThat(bigInDb).isPresent();
        assertThat(bigInDb.get().getState()).isEqualTo(TopicState.WAITING_ON_OTHER);
        assertThat(bigInDb.get().getWaitingOn()).isEqualTo("CSI");
        assertThat(bigInDb.get().getCurrentSummary()).contains("En pause");

        // CDS n'est pas mentionné : il ne doit pas être modifié
        TopicItem cdsAfter = topicItemRepository.findById(cds.getId()).orElseThrow();
        assertThat(cdsAfter.getCurrentSummary()).isEqualTo("URGENT");
        assertThat(cdsAfter.getState()).isEqualTo(TopicState.ACTIONABLE);

        Optional<AdvisoryState> advisory = advisoryStateRepository.findTopByOrderByComputedAtDesc();
        assertThat(advisory).isPresent();
        assertThat(advisory.get().getSuggestedTopicId()).isEqualTo(cds.getId());
    }

    @Test
    void testLegacySingleTopicFormatIsStillAccepted() {
        when(ollamaClient.generate(anyString(), anyString())).thenReturn("""
            {"targetTopicTitle": "BIG", "topicState": "WAITING_ON_OTHER", "waitingOn": "CSI",
             "updatedSummary": "En pause", "recommendationText": "ok", "suggestedTopicTitle": "BIG"}
            """);

        SignalAnalysisResult result = decisionEngineService.processSignal("Pas de dispo pour CSI sur BIG");

        assertThat(result.getTopicUpdates()).hasSize(1);
        TopicItem big = topicItemRepository.findFirstByTitleIgnoreCase("BIG").orElseThrow();
        assertThat(big.getState()).isEqualTo(TopicState.WAITING_ON_OTHER);
        assertThat(big.getWaitingOn()).isEqualTo("CSI");
    }

    @Test
    void testMultiTopicSignalUpdatesEachProjectIndependently() {
        TopicItem cds = topicItemRepository.save(TopicItem.builder()
                .title("CDS").state(TopicState.ACTIONABLE).currentSummary("Intact").build());

        // Le modèle hallucine : mélange d'info entre projets + sujet CDS non mentionné
        when(ollamaClient.generate(anyString(), anyString())).thenReturn("""
            {
              "topicUpdates": [
                {"topicTitle": "ABR", "topicState": "WAITING_ON_OTHER", "waitingOn": "Dominique",
                 "updatedSummary": "En attente des commits de Dominique."},
                {"topicTitle": "CDS", "topicState": "DONE", "updatedSummary": "Hallucination"},
                {"topicTitle": "PDO-SERVICES", "topicState": "ACTIONABLE",
                 "updatedSummary": "Julien doit faire la PR."}
              ],
              "recommendationText": "Avance sur PDO-SERVICES.",
              "suggestedTopicTitle": "PDO-SERVICES"
            }
            """);

        String signal = "ABR - En attente des commits de Dominique.\n"
                + "PDO-SERVICES : Julien devrait faire ma PR.\n"
                + "KIT - On a le go pour la prod.";

        SignalAnalysisResult result = decisionEngineService.processSignal(signal);

        assertThat(result.getTopicUpdates()).extracting("topicTitle")
                .containsExactly("ABR", "PDO-SERVICES", "KIT");
        assertThat(result.getTargetTopicTitle()).isEqualTo("ABR, PDO-SERVICES, KIT");

        TopicItem abr = topicItemRepository.findFirstByTitleIgnoreCase("ABR").orElseThrow();
        assertThat(abr.getWaitingOn()).isEqualTo("Dominique");
        assertThat(abr.getState()).isEqualTo(TopicState.WAITING_ON_OTHER);

        TopicItem pdo = topicItemRepository.findFirstByTitleIgnoreCase("PDO-SERVICES").orElseThrow();
        assertThat(pdo.getCurrentSummary()).isEqualTo("Julien doit faire la PR.");
        assertThat(pdo.getWaitingOn()).isNull();

        // KIT absent de la réponse du modèle : complété à partir de son propre texte uniquement
        TopicItem kit = topicItemRepository.findFirstByTitleIgnoreCase("KIT").orElseThrow();
        assertThat(kit.getCurrentSummary()).isEqualTo("On a le go pour la prod.");
        assertThat(kit.getWaitingOn()).isNull();

        // CDS non mentionné : l'update halluciné est ignoré
        TopicItem cdsAfter = topicItemRepository.findById(cds.getId()).orElseThrow();
        assertThat(cdsAfter.getState()).isEqualTo(TopicState.ACTIONABLE);
        assertThat(cdsAfter.getCurrentSummary()).isEqualTo("Intact");
    }

    @Test
    void testOllamaFailureFallbackKeepsProjectsIsolated() {
        when(ollamaClient.generate(anyString(), anyString())).thenThrow(new RuntimeException("Ollama down"));

        decisionEngineService.processSignal("ABR - En attente des commits de Dominique.\nHCO - LP est en train de checker");

        TopicItem abr = topicItemRepository.findFirstByTitleIgnoreCase("ABR").orElseThrow();
        assertThat(abr.getState()).isEqualTo(TopicState.WAITING_ON_OTHER);
        assertThat(abr.getCurrentSummary()).isEqualTo("En attente des commits de Dominique.");

        TopicItem hco = topicItemRepository.findFirstByTitleIgnoreCase("HCO").orElseThrow();
        assertThat(hco.getState()).isEqualTo(TopicState.ACTIONABLE);
        assertThat(hco.getCurrentSummary()).isEqualTo("LP est en train de checker");
        assertThat(topicItemRepository.count()).isEqualTo(2);
    }

    @Test
    void testExtractProjectBlocks() {
        List<DecisionEngineService.ProjectBlock> blocks = DecisionEngineService.extractProjectBlocks(
                "ABR - premier\nsuite de abr\nPRP : deuxième\nNB: pas un projet\nPRP en attente des stagiaires");

        assertThat(blocks).extracting(DecisionEngineService.ProjectBlock::title).containsExactly("ABR", "PRP");
        assertThat(blocks.get(0).content()).isEqualTo("premier\nsuite de abr");
        assertThat(blocks.get(1).content()).contains("deuxième").contains("NB: pas un projet");
        assertThat(DecisionEngineService.extractProjectBlocks("Pas de dispo cette semaine pour CSI sur BIG")).isEmpty();
    }
}
