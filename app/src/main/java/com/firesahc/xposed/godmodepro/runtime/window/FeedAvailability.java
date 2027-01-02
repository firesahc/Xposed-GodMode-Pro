package com.firesahc.xposed.godmodepro.runtime.window;

/** Result of observing the selected node's enclosing card. Names are stable V12 wire values. */
public enum FeedAvailability {
    AVAILABLE,
    NOT_IN_LIST,
    ROOT_SELECTED,
    CONTAINER_AMBIGUOUS,
    BINDING_UNKNOWN,
    INCOMPLETE,
    UNSUPPORTED
}
