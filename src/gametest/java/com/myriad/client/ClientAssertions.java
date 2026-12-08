package com.myriad.client;

/** Same fail-fast assertions for checks that require the physical client class loader. */
public final class ClientAssertions {
    private int count;
    public void assertTrue(boolean passed, String message) {
        count++;
        if (!passed) throw new AssertionError(message);
    }
    public int count() { return count; }
}
