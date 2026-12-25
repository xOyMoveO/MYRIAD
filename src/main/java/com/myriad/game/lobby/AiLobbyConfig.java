package com.myriad.game.lobby;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.myriad.character.CharacterType;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.AiStatAssist;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/**
 * Validated configuration for an AI-fill 3v3 match (singleplayer or multiplayer invite).
 *
 * <p>Slots 0..2 belong to Team Alpha (甲队); slots 3..5 belong to Team Beta (乙队).
 * Difficulty and stat-assist settings are completely independent and support global, per-team,
 * and per-AI-slot overrides. Role pinning is strictly singleplayer-only.
 */
public final class AiLobbyConfig {
    public static final int TOTAL_SLOTS = 6;
    public static final int TEAM_SLOTS = 3;

    public enum TeamSplitMode {
        MANUAL_SIDES("manual"),
        RANDOM_BALANCED("random");

        public final String id;

        TeamSplitMode(String id) {
            this.id = id;
        }

        public static TeamSplitMode byId(String raw) {
            if (raw != null) {
                for (TeamSplitMode m : values()) {
                    if (m.id.equalsIgnoreCase(raw)) return m;
                }
            }
            return MANUAL_SIDES;
        }
    }

    public record ValidationResult(boolean valid, String reason) {
        public static final ValidationResult OK = new ValidationResult(true, "");

        public static ValidationResult fail(String reason) {
            return new ValidationResult(false, reason == null ? "invalid" : reason);
        }
    }

    private AiDifficulty globalDifficulty = AiDifficulty.DEFAULT;
    private AiDifficulty alphaDifficulty;
    private AiDifficulty betaDifficulty;
    private final AiDifficulty[] slotDifficulties = new AiDifficulty[TOTAL_SLOTS];

    private AiStatAssist globalAssist = AiStatAssist.NONE;
    private AiStatAssist alphaAssist;
    private AiStatAssist betaAssist;
    private final AiStatAssist[] slotAssists = new AiStatAssist[TOTAL_SLOTS];

    /** Singleplayer-only per-slot pinned hero ID (from AiHeroPool). Empty string means auto. */
    private final String[] slotPinnedRoles = new String[]{"", "", "", "", "", ""};

    public static AiLobbyConfig defaults() {
        return new AiLobbyConfig();
    }

    public AiLobbyConfig copy() {
        AiLobbyConfig c = new AiLobbyConfig();
        c.globalDifficulty = this.globalDifficulty;
        c.alphaDifficulty = this.alphaDifficulty;
        c.betaDifficulty = this.betaDifficulty;
        System.arraycopy(this.slotDifficulties, 0, c.slotDifficulties, 0, TOTAL_SLOTS);
        c.globalAssist = this.globalAssist;
        c.alphaAssist = this.alphaAssist;
        c.betaAssist = this.betaAssist;
        System.arraycopy(this.slotAssists, 0, c.slotAssists, 0, TOTAL_SLOTS);
        System.arraycopy(this.slotPinnedRoles, 0, c.slotPinnedRoles, 0, TOTAL_SLOTS);
        return c;
    }

    public static boolean isAlpha(int slot) {
        return slot >= 0 && slot < TEAM_SLOTS;
    }

    public AiDifficulty globalDifficulty() { return globalDifficulty; }
    public AiDifficulty alphaDifficulty() { return alphaDifficulty; }
    public AiDifficulty betaDifficulty() { return betaDifficulty; }
    public AiDifficulty slotDifficulty(int slot) { return slot >= 0 && slot < TOTAL_SLOTS ? slotDifficulties[slot] : null; }

    public AiStatAssist globalAssist() { return globalAssist; }
    public AiStatAssist alphaAssist() { return alphaAssist; }
    public AiStatAssist betaAssist() { return betaAssist; }
    public AiStatAssist slotAssist(int slot) { return slot >= 0 && slot < TOTAL_SLOTS ? slotAssists[slot] : null; }

    public String slotPinnedRole(int slot) {
        return slot >= 0 && slot < TOTAL_SLOTS ? slotPinnedRoles[slot] : "";
    }

    public boolean hasSlotOverride(int slot) {
        if (slot < 0 || slot >= TOTAL_SLOTS) return false;
        return slotDifficulties[slot] != null || slotAssists[slot] != null;
    }

    public AiLobbyConfig setGlobalDifficulty(AiDifficulty diff) {
        this.globalDifficulty = diff == null ? AiDifficulty.DEFAULT : diff;
        return this;
    }

    public AiLobbyConfig setTeamDifficulty(boolean alpha, AiDifficulty diff) {
        if (alpha) this.alphaDifficulty = diff;
        else this.betaDifficulty = diff;
        return this;
    }

    public AiLobbyConfig setSlotDifficulty(int slot, AiDifficulty diff) {
        if (slot >= 0 && slot < TOTAL_SLOTS) this.slotDifficulties[slot] = diff;
        return this;
    }

    public AiLobbyConfig setGlobalAssist(AiStatAssist assist) {
        this.globalAssist = assist == null ? AiStatAssist.NONE : assist;
        return this;
    }

    public AiLobbyConfig setTeamAssist(boolean alpha, AiStatAssist assist) {
        if (alpha) this.alphaAssist = assist;
        else this.betaAssist = assist;
        return this;
    }

    public AiLobbyConfig setSlotAssist(int slot, AiStatAssist assist) {
        if (slot >= 0 && slot < TOTAL_SLOTS) this.slotAssists[slot] = assist;
        return this;
    }

    public AiLobbyConfig setSlotPinnedRole(int slot, String roleId) {
        if (slot >= 0 && slot < TOTAL_SLOTS) {
            this.slotPinnedRoles[slot] = roleId == null ? "" : roleId.trim();
        }
        return this;
    }

    /** Clears per-slot overrides when a human vacates a slot so the newly freed AI seat inherits team config. */
    public void clearSlotOverrides(int slot) {
        if (slot < 0 || slot >= TOTAL_SLOTS) return;
        slotDifficulties[slot] = null;
        slotAssists[slot] = null;
    }

    /** "恢复全自动": clears pinned roles and per-team / per-slot difficulty overrides. */
    public AiLobbyConfig resetAllAuto() {
        alphaDifficulty = null;
        betaDifficulty = null;
        Arrays.fill(slotDifficulties, null);
        Arrays.fill(slotPinnedRoles, "");
        return this;
    }

    public AiDifficulty effectiveTeamDifficulty(boolean alpha) {
        AiDifficulty team = alpha ? alphaDifficulty : betaDifficulty;
        return team != null ? team : globalDifficulty;
    }

    public AiStatAssist effectiveTeamAssist(boolean alpha) {
        AiStatAssist team = alpha ? alphaAssist : betaAssist;
        return team != null ? team : globalAssist;
    }

    public AiDifficulty effectiveDifficulty(int slot) {
        if (slot < 0 || slot >= TOTAL_SLOTS) return globalDifficulty;
        if (slotDifficulties[slot] != null) return slotDifficulties[slot];
        return effectiveTeamDifficulty(isAlpha(slot));
    }

    public AiStatAssist effectiveAssist(int slot) {
        if (slot < 0 || slot >= TOTAL_SLOTS) return globalAssist;
        if (slotAssists[slot] != null) return slotAssists[slot];
        return effectiveTeamAssist(isAlpha(slot));
    }

    /** Validates assist bounds/step and solo-only unique 6-hero pool pins. */
    public ValidationResult validate(boolean soloMode) {
        ValidationResult check = validateAssist(globalAssist, "global");
        if (!check.valid()) return check;
        if (alphaAssist != null) {
            check = validateAssist(alphaAssist, "alpha");
            if (!check.valid()) return check;
        }
        if (betaAssist != null) {
            check = validateAssist(betaAssist, "beta");
            if (!check.valid()) return check;
        }
        Set<String> pinned = new HashSet<>();
        for (int i = 0; i < TOTAL_SLOTS; i++) {
            if (slotAssists[i] != null) {
                check = validateAssist(slotAssists[i], "slot_" + i);
                if (!check.valid()) return check;
            }
            String role = slotPinnedRoles[i];
            if (role != null && !role.isBlank()) {
                if (!soloMode) {
                    return ValidationResult.fail("pin_not_allowed_in_multiplayer");
                }
                if (i == 0) {
                    return ValidationResult.fail("cannot_pin_human_slot");
                }
                CharacterType type = CharacterType.byId(role);
                if (!AiHeroPool.contains(type)) {
                    return ValidationResult.fail("pin_out_of_pool:" + role);
                }
                if (!pinned.add(type.getId())) {
                    return ValidationResult.fail("duplicate_pin:" + role);
                }
            }
        }
        return ValidationResult.OK;
    }

    private static ValidationResult validateAssist(AiStatAssist assist, String scope) {
        if (assist == null) return ValidationResult.OK;
        var res = AiStatAssist.validate(assist.damagePercent(), assist.tankinessPercent(), assist.incomePercent());
        return res.valid() ? ValidationResult.OK : ValidationResult.fail(scope + ":" + res.reason());
    }

    public boolean isUniformDifficulty(boolean[] humanOccupied) {
        AiDifficulty seen = null;
        for (int i = 0; i < TOTAL_SLOTS; i++) {
            if (humanOccupied != null && i < humanOccupied.length && humanOccupied[i]) continue;
            AiDifficulty d = effectiveDifficulty(i);
            if (seen == null) seen = d;
            else if (seen != d) return false;
        }
        return true;
    }

    public boolean hasAnyNonDefaultAssist(boolean[] humanOccupied) {
        for (int i = 0; i < TOTAL_SLOTS; i++) {
            if (humanOccupied != null && i < humanOccupied.length && humanOccupied[i]) continue;
            if (!effectiveAssist(i).isDefault()) return true;
        }
        return false;
    }

    public String toJsonString() {
        JsonObject root = new JsonObject();
        root.addProperty("gDiff", globalDifficulty.id());
        if (alphaDifficulty != null) root.addProperty("aDiff", alphaDifficulty.id());
        if (betaDifficulty != null) root.addProperty("bDiff", betaDifficulty.id());
        root.add("gAssist", assistToJson(globalAssist));
        if (alphaAssist != null) root.add("aAssist", assistToJson(alphaAssist));
        if (betaAssist != null) root.add("bAssist", assistToJson(betaAssist));

        JsonArray sDiffs = new JsonArray();
        JsonArray sAssists = new JsonArray();
        JsonArray sPins = new JsonArray();
        for (int i = 0; i < TOTAL_SLOTS; i++) {
            sDiffs.add(slotDifficulties[i] == null ? "" : slotDifficulties[i].id());
            if (slotAssists[i] == null) sAssists.add("");
            else sAssists.add(assistToJson(slotAssists[i]));
            sPins.add(slotPinnedRoles[i] == null ? "" : slotPinnedRoles[i]);
        }
        root.add("sDiffs", sDiffs);
        root.add("sAssists", sAssists);
        root.add("sPins", sPins);
        return root.toString();
    }

    /**
     * Parses raw client config JSON strictly; returns null on malformed payload or out-of-bounds assist
     * values (so the server explicitly rejects invalid values rather than silently clamping).
     */
    public static AiLobbyConfig parseStrict(String json) {
        if (json == null || json.isBlank()) return defaults();
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            AiLobbyConfig cfg = new AiLobbyConfig();
            if (root.has("gDiff")) {
                AiDifficulty d = parseDiffStrict(root.get("gDiff").getAsString(), false);
                if (d == null) return null;
                cfg.globalDifficulty = d;
            }
            if (root.has("aDiff") && !root.get("aDiff").getAsString().isBlank()) {
                AiDifficulty d = parseDiffStrict(root.get("aDiff").getAsString(), true);
                if (d == null) return null;
                cfg.alphaDifficulty = d;
            }
            if (root.has("bDiff") && !root.get("bDiff").getAsString().isBlank()) {
                AiDifficulty d = parseDiffStrict(root.get("bDiff").getAsString(), true);
                if (d == null) return null;
                cfg.betaDifficulty = d;
            }
            if (root.has("gAssist")) {
                AiStatAssist a = assistFromJsonStrict(root.get("gAssist"));
                if (a == null) return null;
                cfg.globalAssist = a;
            }
            if (root.has("aAssist")) {
                AiStatAssist a = assistFromJsonStrict(root.get("aAssist"));
                if (a == null) return null;
                cfg.alphaAssist = a;
            }
            if (root.has("bAssist")) {
                AiStatAssist a = assistFromJsonStrict(root.get("bAssist"));
                if (a == null) return null;
                cfg.betaAssist = a;
            }
            if (root.has("sDiffs")) {
                JsonArray arr = root.getAsJsonArray("sDiffs");
                if (arr.size() != TOTAL_SLOTS) return null;
                for (int i = 0; i < TOTAL_SLOTS; i++) {
                    String s = arr.get(i).getAsString();
                    if (!s.isBlank()) {
                        AiDifficulty d = parseDiffStrict(s, true);
                        if (d == null) return null;
                        cfg.slotDifficulties[i] = d;
                    }
                }
            }
            if (root.has("sAssists")) {
                JsonArray arr = root.getAsJsonArray("sAssists");
                if (arr.size() != TOTAL_SLOTS) return null;
                for (int i = 0; i < TOTAL_SLOTS; i++) {
                    JsonElement el = arr.get(i);
                    if (el.isJsonPrimitive() && el.getAsString().isBlank()) continue;
                    AiStatAssist a = assistFromJsonStrict(el);
                    if (a == null) return null;
                    cfg.slotAssists[i] = a;
                }
            }
            if (root.has("sPins")) {
                JsonArray arr = root.getAsJsonArray("sPins");
                if (arr.size() != TOTAL_SLOTS) return null;
                for (int i = 0; i < TOTAL_SLOTS; i++) {
                    cfg.slotPinnedRoles[i] = arr.get(i).getAsString().trim();
                }
            }
            return cfg;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static AiDifficulty parseDiffStrict(String raw, boolean allowBlank) {
        if (raw == null || raw.isBlank()) return allowBlank ? null : AiDifficulty.DEFAULT;
        for (AiDifficulty d : AiDifficulty.values()) {
            if (d.id().equalsIgnoreCase(raw)) return d;
        }
        return null;
    }

    private static JsonObject assistToJson(AiStatAssist assist) {
        JsonObject o = new JsonObject();
        o.addProperty("d", assist.damagePercent());
        o.addProperty("t", assist.tankinessPercent());
        o.addProperty("e", assist.incomePercent());
        return o;
    }

    private static AiStatAssist assistFromJsonStrict(JsonElement el) {
        if (el == null || !el.isJsonObject()) return null;
        JsonObject o = el.getAsJsonObject();
        if (!o.has("d") || !o.has("t") || !o.has("e")) return null;
        int d = o.get("d").getAsInt();
        int t = o.get("t").getAsInt();
        int e = o.get("e").getAsInt();
        var check = AiStatAssist.validate(d, t, e);
        return check.valid() ? check.value() : null;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof AiLobbyConfig that)) return false;
        return globalDifficulty == that.globalDifficulty
                && alphaDifficulty == that.alphaDifficulty
                && betaDifficulty == that.betaDifficulty
                && Objects.equals(globalAssist, that.globalAssist)
                && Objects.equals(alphaAssist, that.alphaAssist)
                && Objects.equals(betaAssist, that.betaAssist)
                && Arrays.equals(slotDifficulties, that.slotDifficulties)
                && Arrays.equals(slotAssists, that.slotAssists)
                && Arrays.equals(slotPinnedRoles, that.slotPinnedRoles);
    }

    @Override
    public int hashCode() {
        int result = Objects.hash(globalDifficulty, alphaDifficulty, betaDifficulty, globalAssist, alphaAssist, betaAssist);
        result = 31 * result + Arrays.hashCode(slotDifficulties);
        result = 31 * result + Arrays.hashCode(slotAssists);
        result = 31 * result + Arrays.hashCode(slotPinnedRoles);
        return result;
    }
}
