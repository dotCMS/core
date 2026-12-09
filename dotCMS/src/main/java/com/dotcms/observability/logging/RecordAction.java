package com.dotcms.observability.logging;

/** The action a record-of-changes entry describes. */
public enum RecordAction {
    TURNED_ON,
    EXTENDED,
    TURNED_OFF,
    ENDED_BY_TIME,
    LEVEL_SET,
    LEVEL_REVERTED
}
