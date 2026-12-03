package com.agenda.topic;

public enum TopicState {
    ACTIONABLE,
    WAITING_ON_OTHER,
    SNOOZED,
    DONE;

    public boolean isOpen() {
        return this != DONE;
    }

    public boolean isParked() {
        return this == WAITING_ON_OTHER || this == SNOOZED;
    }
}
