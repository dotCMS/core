package com.dotcms.observability.logging;

/** The state of a logging change. ACTIVE is the only state that can change; the other three are final. */
public enum ChangeStatus {
    ACTIVE,
    ENDED_BY_TIME,
    TURNED_OFF,
    ENDED_BY_RESTART
}
