package com.myriad.game.signal;

/**
 * Indices 0–6 are AI orders only on the world wheel. The wheel ends at 8.
 * The map also uses 7/8 as human intentions and has its own additional callouts.
 */
public record SignalChoice(String key, int color, float pitch) {
    private static final SignalChoice[] CHOICES = choices();
    public static final int COUNT = CHOICES.length;
    public static final int MOVING = 7, DEFEND = 8, VISION = 9, SUSPECTED_WARD = 10, RECALL = 11;
    private static final SignalChoice[] MAP_ONLY = {
            new SignalChoice("signal.myriad.vision", 0xFF75CDF3, 1.15f),
            new SignalChoice("signal.myriad.suspected_ward", 0xFFFFC18B, .94f),
            new SignalChoice("signal.myriad.recall", 0xFFC9AEFF, .82f)
    };
    public static boolean validMap(int id) { return id >= 0 && id < COUNT + MAP_ONLY.length; }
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
    public static SignalChoice get(int id) { return id < COUNT ? CHOICES[id] : MAP_ONLY[id - COUNT]; }
}
