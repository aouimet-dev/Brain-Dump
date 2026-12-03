package com.agenda;

import com.agenda.topic.Topic;
import com.agenda.topic.TopicState;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;

/** Projets en mémoire pour les tests unitaires (sans base). */
public final class TestTopics {

    private TestTopics() {
    }

    public static Topic topic(long id, String title, String... aliases) {
        var topic = new Topic(title);
        ReflectionTestUtils.setField(topic, "id", id);
        for (var alias : aliases) topic.addAlias(alias);
        topic.setUpdatedAt(LocalDateTime.now());
        return topic;
    }

    public static Topic topic(long id, String title, TopicState state) {
        var topic = topic(id, title);
        topic.setState(state);
        return topic;
    }
}
