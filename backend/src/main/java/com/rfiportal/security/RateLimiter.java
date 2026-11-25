package com.rfiportal.security;

/** Fixed-budget limiter keyed by an arbitrary string (e.g. client IP). */
public interface RateLimiter {

    /** Records an attempt for the key; false when the budget for the window is already used up. */
    boolean tryAcquire(String key);

    /** Forgets all state (tests). */
    void reset();
}
