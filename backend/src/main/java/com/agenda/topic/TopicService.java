package com.agenda.topic;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** Actions directes de l'utilisateur sur un projet (boutons de l'interface). */
@Service
public class TopicService {

    private final TopicRepository topics;
    private final NoteRepository notes;
    private final Clock clock;

    TopicService(TopicRepository topics, NoteRepository notes, Clock clock) {
        this.topics = topics;
        this.notes = notes;
        this.clock = clock;
    }

    @Transactional
    public TopicDto complete(long id) {
        var topic = find(id);
        topic.setState(TopicState.DONE);
        return TopicDto.of(topic);
    }

    @Transactional
    public TopicDto snooze(long id, int days) {
        var topic = find(id);
        var wake = LocalDateTime.now(clock).toLocalDate().plusDays(Math.max(1, days)).atTime(9, 0);
        topic.park(TopicState.SNOOZED, topic.getWaitingOn(), wake);
        return TopicDto.of(topic);
    }

    @Transactional
    public TopicDto update(long id, TopicPatch patch) {
        var topic = find(id);
        if (patch.title() != null && !patch.title().isBlank()) topic.setTitle(patch.title().strip());
        if (patch.summary() != null) topic.setCurrentSummary(patch.summary());
        if (patch.nextStep() != null) topic.setNextStep(patch.nextStep());
        if (patch.state() == TopicState.ACTIONABLE) topic.activate();
        else if (patch.state() != null) topic.setState(patch.state());
        if (patch.waitingOn() != null) topic.setWaitingOn(patch.waitingOn());
        if (patch.wakeUpAt() != null) topic.setWakeUpAt(patch.wakeUpAt());
        if (patch.dueOn() != null) topic.setDueOn(patch.dueOn());
        if (patch.priority() != null) topic.setPriority(patch.priority());
        if (patch.effort() != null) topic.setEffort(patch.effort());
        return TopicDto.of(topic);
    }

    @Transactional
    public void delete(long id) {
        notes.deleteByTopicId(id);
        topics.deleteById(id);
    }

    /**
     * Fusionne {@code sourceId} dans {@code targetId} : les notes de la source passent à la cible, ses noms (titre
     * et alias) deviennent des alias de la cible (sauf ceux qu'elle porte déjà), puis la source est supprimée.
     * Tout ou rien : une seule transaction.
     */
    @Transactional
    public MergeResult merge(long sourceId, long targetId) {
        if (sourceId == targetId) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Impossible de fusionner un projet avec lui-même");
        }
        var source = find(sourceId);
        var target = find(targetId);
        var aliases = new ArrayList<String>();
        source.names().map(String::strip).filter(name -> !name.isEmpty()).forEach(name -> {
            if (target.names().noneMatch(name::equalsIgnoreCase)) {
                target.addAlias(name);
                aliases.add(name);
            }
        });
        int moved = notes.moveNotes(sourceId, targetId);
        topics.delete(source);
        return new MergeResult(TopicDto.of(target), moved, List.copyOf(aliases));
    }

    @Transactional(readOnly = true)
    public List<NoteDto> notes(long id) {
        return notes.findByTopicIdOrderByCreatedAtDesc(id).stream().map(NoteDto::of).toList();
    }

    /** Ramène dans « à faire » les projets dont la date de réveil est passée. */
    @Transactional
    public List<Topic> wakeDue() {
        var due = topics.findByStateInAndWakeUpAtLessThanEqual(
                List.of(TopicState.WAITING_ON_OTHER, TopicState.SNOOZED), LocalDateTime.now(clock));
        due.forEach(Topic::activate);
        return due;
    }

    private Topic find(long id) {
        return topics.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Projet introuvable : " + id));
    }
}
