package com.myriad.client.render;

import com.myriad.client.state.ClientPreferences.Option;

public final class HealthOptions {
    public enum Toggle { NUMBERS, LAST_HIT, TRAIL, SELF, RESOURCE }
    private HealthOptions() {}
    public static boolean enabled(Toggle key) { return Option.valueOf(key.name()).on(); }
    public static int scale() { return Option.HEALTH_SCALE.value(); }
    public static void toggle(Toggle key) { Option.valueOf(key.name()).toggle(); }
    public static void resize(int amount) { Option.HEALTH_SCALE.set(scale()+amount); }
}
