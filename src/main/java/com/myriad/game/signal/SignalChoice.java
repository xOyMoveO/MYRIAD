package com.myriad.game.signal;

/**
 * Wire indices 0–6 retain the commands understood by the AI. The two new human
 * callouts are informational only, never aliased to a different tactical order.
 */
public record SignalChoice(String key, int color, float pitch) {
    private static final SignalChoice[] CHOICES = choices();
    public static final int COUNT = CHOICES.length;
    private static SignalChoice[] choices() {
        var commands = TeamSignalKind.values();
        var choices = new SignalChoice[commands.length + 2];
        for (var command : commands) choices[command.ordinal()] = new SignalChoice(
                command.key(), command.color, command.pitch);
        choices[commands.length] = new SignalChoice("signal.myriad.moving", 0xFF75E3A8, 1.1f);
        choices[commands.length + 1] = new SignalChoice("signal.myriad.defend", 0xFF93A6FF, .88f);
        return choices;
    }
    public static boolean valid(int id) { return id >= 0 && id < COUNT; }
    public static SignalChoice get(int id) { return CHOICES[id]; }
}
