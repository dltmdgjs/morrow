package com.daniel.health.morrow.remote;

interface SessionStore {
    SessionSnapshot current();
    void replace(SessionSnapshot next);
    boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next);
    boolean clearIfCurrent(SessionSnapshot expected);
    SessionSnapshot clear();
    default boolean lastClearWasPersistent() { return true; }
}
