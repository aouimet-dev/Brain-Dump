package com.agenda.service;

import com.agenda.dto.AdvisoryDto;
import com.agenda.dto.AgendaDashboardDto;
import com.agenda.dto.SignalLogDto;
import com.agenda.dto.TopicItemDto;
import com.agenda.dto.UpdateTopicRequestDto;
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

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class AgendaDashboardService {

    private final TopicItemRepository topicItemRepository;
    private final AdvisoryStateRepository advisoryStateRepository;
    private final SignalLogRepository signalLogRepository;

    @Transactional(readOnly = true)
    public AgendaDashboardDto getDashboard() {
        // 1. Tous les items
        List<TopicItem> allItems = topicItemRepository.findAll();
        Map<Long, TopicItem> itemMap = allItems.stream()
                .collect(Collectors.toMap(TopicItem::getId, Function.identity()));

        // 2. Actionable topics triés (QUICK_WIN en premier)
        List<TopicItemDto> actionable = allItems.stream()
                .filter(i -> i.getState() == TopicState.ACTIONABLE)
                .sorted(Comparator.comparing((TopicItem i) -> i.getEstimatedEffort() == EffortEstimate.QUICK_WIN ? 0 : 1)
                        .thenComparing(TopicItem::getUpdatedAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .map(this::mapToDto)
                .toList();

        // 3. Waiting / Snoozed topics
        List<TopicItemDto> waiting = allItems.stream()
                .filter(i -> i.getState() == TopicState.WAITING_ON_OTHER || i.getState() == TopicState.SNOOZED)
                .sorted(Comparator.comparing(TopicItem::getWakeUpAt, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(TopicItem::getUpdatedAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .map(this::mapToDto)
                .toList();

        // 4. Done topics
        List<TopicItemDto> done = allItems.stream()
                .filter(i -> i.getState() == TopicState.DONE)
                .sorted(Comparator.comparing(TopicItem::getUpdatedAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .map(this::mapToDto)
                .toList();

        // 5. Active Advisory
        AdvisoryDto advisoryDto = advisoryStateRepository.findTopByOrderByComputedAtDesc()
                .map(adv -> {
                    String suggestedTitle = null;
                    if (adv.getSuggestedTopicId() != null && itemMap.containsKey(adv.getSuggestedTopicId())) {
                        suggestedTitle = itemMap.get(adv.getSuggestedTopicId()).getTitle();
                    }
                    return AdvisoryDto.builder()
                            .id(adv.getId())
                            .recommendationText(adv.getRecommendationText())
                            .suggestedTopicId(adv.getSuggestedTopicId())
                            .suggestedTopicTitle(suggestedTitle)
                            .reasoning(adv.getReasoning())
                            .computedAt(adv.getComputedAt())
                            .build();
                })
                .orElse(null);

        // 6. Recent Signals
        List<SignalLogDto> recentSignals = signalLogRepository.findTop20ByOrderByCreatedAtDesc().stream()
                .map(log -> {
                    String title = null;
                    if (log.getTopicId() != null && itemMap.containsKey(log.getTopicId())) {
                        title = itemMap.get(log.getTopicId()).getTitle();
                    }
                    return SignalLogDto.builder()
                            .id(log.getId())
                            .topicId(log.getTopicId())
                            .topicTitle(title)
                            .rawContent(log.getRawContent())
                            .createdAt(log.getCreatedAt())
                            .build();
                })
                .toList();

        return AgendaDashboardDto.builder()
                .activeAdvisory(advisoryDto)
                .actionableTopics(actionable)
                .waitingTopics(waiting)
                .doneTopics(done)
                .recentSignals(recentSignals)
                .build();
    }

    @Transactional(readOnly = true)
    public List<SignalLogDto> getSignalsForTopic(Long topicId) {
        String title = topicItemRepository.findById(topicId).map(TopicItem::getTitle).orElse(null);
        return signalLogRepository.findByTopicIdOrderByCreatedAtDesc(topicId).stream()
                .map(log -> SignalLogDto.builder()
                        .id(log.getId())
                        .topicId(log.getTopicId())
                        .topicTitle(title)
                        .rawContent(log.getRawContent())
                        .createdAt(log.getCreatedAt())
                        .build())
                .toList();
    }

    @Transactional
    public TopicItemDto markTopicAsDone(Long topicId) {
        TopicItem topic = topicItemRepository.findById(topicId)
                .orElseThrow(() -> new IllegalArgumentException("Sujet non trouvé: " + topicId));
        topic.setState(TopicState.DONE);
        final TopicItem savedTopic = topicItemRepository.save(topic);

        // Mettre à jour l'advisory pour pointer vers le prochain sujet actionable s'il existe
        topicItemRepository.findByState(TopicState.ACTIONABLE).stream().findFirst().ifPresent(next -> {
            AdvisoryState newAdvisory = AdvisoryState.builder()
                    .recommendationText("Sujet '" + savedTopic.getTitle() + "' terminé ! Enchaîne maintenant avec : " + next.getTitle())
                    .suggestedTopicId(next.getId())
                    .reasoning("Suite à la complétion du sujet précédent, le prochain sujet actionnable est sélectionné.")
                    .computedAt(LocalDateTime.now())
                    .build();
            advisoryStateRepository.save(newAdvisory);
        });

        return mapToDto(savedTopic);
    }

    @Transactional
    public TopicItemDto snoozeTopic(Long topicId, Integer days, Integer hours, LocalDateTime wakeUpAt) {
        TopicItem topic = topicItemRepository.findById(topicId)
                .orElseThrow(() -> new IllegalArgumentException("Sujet non trouvé: " + topicId));

        LocalDateTime targetDate = wakeUpAt;
        if (targetDate == null) {
            LocalDateTime now = LocalDateTime.now();
            if (days != null && days > 0) {
                targetDate = now.plusDays(days);
            } else if (hours != null && hours > 0) {
                targetDate = now.plusHours(hours);
            } else {
                targetDate = now.plusDays(1);
            }
        }

        topic.setState(TopicState.SNOOZED);
        topic.setWakeUpAt(targetDate);
        topic = topicItemRepository.save(topic);
        return mapToDto(topic);
    }

    @Transactional
    public TopicItemDto updateTopic(Long topicId, UpdateTopicRequestDto request) {
        TopicItem topic = topicItemRepository.findById(topicId)
                .orElseThrow(() -> new IllegalArgumentException("Sujet non trouvé: " + topicId));

        if (request.getTitle() != null && !request.getTitle().isBlank()) {
            topic.setTitle(request.getTitle());
        }
        if (request.getCurrentSummary() != null) {
            topic.setCurrentSummary(request.getCurrentSummary());
        }
        if (request.getState() != null) {
            topic.setState(request.getState());
        }
        if (request.getWaitingOn() != null) {
            topic.setWaitingOn(request.getWaitingOn());
        }
        if (request.getWakeUpAt() != null) {
            topic.setWakeUpAt(request.getWakeUpAt());
        }
        if (request.getEstimatedEffort() != null) {
            topic.setEstimatedEffort(request.getEstimatedEffort());
        }

        topic = topicItemRepository.save(topic);
        return mapToDto(topic);
    }

    @Transactional
    public void deleteTopic(Long topicId) {
        topicItemRepository.deleteById(topicId);
    }

    private TopicItemDto mapToDto(TopicItem item) {
        return TopicItemDto.builder()
                .id(item.getId())
                .title(item.getTitle())
                .currentSummary(item.getCurrentSummary())
                .state(item.getState())
                .waitingOn(item.getWaitingOn())
                .wakeUpAt(item.getWakeUpAt())
                .estimatedEffort(item.getEstimatedEffort())
                .contextData(item.getContextData())
                .createdAt(item.getCreatedAt())
                .updatedAt(item.getUpdatedAt())
                .build();
    }
}
