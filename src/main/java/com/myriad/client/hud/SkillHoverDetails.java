package com.myriad.client.hud;

import com.myriad.client.ClientDataHolder;
import com.myriad.client.overlay.ControlStatusOverlay;
import com.myriad.client.state.YikeClientState;
import com.myriad.character.AttributeSpecializations;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.myriad.character.CharacterType;
import com.myriad.character.ability.AbilityFormulaText;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.yike.RainbowShell;
import com.myriad.character.skills.huzuo.TwinRules;
import com.myriad.client.state.TwinClient;
import com.myriad.character.skills.yike.YikeStance.ShotForm;
import com.myriad.network.NetworkSetup.PlayerDataPayload;
import com.myriad.registry.ModAttributes;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;

/** Short, localized learning previews. All live inputs belong to the panel owner's snapshot. */
public record SkillHoverDetails(String name, String group, String rank, boolean locked, String summary,
        String costs, String timer, List<String> metrics, List<SkillTooltipDescriptions.MetricLine> metricEntries,
        boolean hasDamage, String condition, String usual) {
    private static final String PREFIX = "screen.myriad.hover.";
    private static final String[] GROUPS = {"passive", "regular", "main", "ultimate"};
    private record Metric(Integer damage, Integer support, List<List<String>> values) {}
    private static final Map<String, List<Metric>> METRICS = readMetrics();

    private static Map<String, List<Metric>> readMetrics() {
        var stream = SkillHoverDetails.class.getResourceAsStream("/assets/myriad/skill_choice/metrics.json");
        try (var reader = new InputStreamReader(Objects.requireNonNull(stream), StandardCharsets.UTF_8)) {
            return new Gson().fromJson(reader, new TypeToken<Map<String, List<Metric>>>() {});
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static String text(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }

    private static String label(String key, Object... args) {
        return text(PREFIX + key, args);
    }

    private static String seconds(int ticks) { return AbilityFormulaText.amount(ticks / 20.0); }
    /** Fixed one-decimal format keeps live countdown width stable so trailing units never jitter. */
    private static String liveSeconds(int ticks) {
        return String.format(java.util.Locale.ROOT, "%.1f", Math.max(0, ticks) / 20.0);
    }

    public static String passiveStatus(int rank, int level) {
        if (rank == 0) return label("passive_offer", FirstGroupSkills.passiveRank(level));
        if (rank >= 5) return label("max", rank);
        return label("passive_next", rank, rank * 3 + 1);
    }

    /** Static mechanic rows use the same rank table as the live hover, excluding separately rendered formulas. */
    static List<SkillTooltipDescriptions.MetricLine> previewStats(AbilitySkill skill, int rank) {
        String id = skill.getId();
        var fields = METRICS.getOrDefault(id, List.of());
        var result = new ArrayList<SkillTooltipDescriptions.MetricLine>();
        for (int index = 0; index < fields.size(); index++) {
            var metric = fields.get(index);
            if (metric.damage != null || metric.support != null || metric.values == null) continue;
            var args = metric.values.stream()
                    .map(values -> values.get(Math.clamp(rank - 1, 0, values.size() - 1))).toArray();
            String key = "skill.myriad." + id + ".hover.stat" + index;
            if (!Language.getInstance().has(key)) continue;
            String primary = text(key, args);
            result.add(new SkillTooltipDescriptions.MetricLine(SkillTooltipDescriptions.MetricKind.STAT,
                    primary, metricGrowthSuffix(metric.values, rank, skill.maxRank())));
        }
        return List.copyOf(result);
    }

    public static SkillHoverDetails describe(AbilitySkill skill, PlayerDataPayload data) {
        String id = skill.getId();
        String prefix = "skill.myriad." + id + ".hover.";
        var ranks = data.skillLevels();
        int paid = ranks.getOrDefault(id, 0);
        int opposite = FirstGroupSkills.opposite(skill.index());
        boolean locked = opposite >= 0 && ranks.getOrDefault(FirstGroupSkills.node(skill.role(), opposite).getId(), 0) > 0;
        boolean preview = !skill.baseAvailable() && paid == 0;
        boolean automatic = skill.isPassive() && !data.buffs().containsKey("g1_legacy_skill_budget");
        int rank = preview ? (automatic ? FirstGroupSkills.passiveRank(data.level()) : 1) : paid;
        String status;
        if (locked) status = label("locked");
        else if (automatic) status = passiveStatus(paid, data.level());
        else if (paid >= skill.maxRank()) status = label("max", paid);
        else if (skill.baseAvailable()) status = text("screen.myriad.rivet.anchor_rank", paid, skill.maxRank());
        else status = preview ? label("preview") : label("rank", paid, skill.maxRank());

        String group = text("screen.myriad.g1." + GROUPS[skill.index() / 2]);
        if (opposite >= 0) group += (skill.index() % 2 == 0 ? " A" : " B");
        String normal = text(prefix + "summary");
        PlayerDataPayload liveSnapshot = skill.role().equals(data.characterId()) ? data : null;
        var liveAttrs = liveSnapshot == null ? Map.<String, Double>of() : liveSnapshot.attrs();
        double livePower = liveAttrs.getOrDefault(ModAttributes.SPELL_POWER.value().getDescriptionId(),
                FirstGroupGrowth.baselineSpellPower());
        var liveRole = CharacterType.byId(skill.role());
        double liveAttack = liveAttrs.getOrDefault(ModAttributes.PHYSICAL_ATTACK.value().getDescriptionId(),
                FirstGroupGrowth.baselinePhysicalAttack(liveRole));
        double liveBonusPhysical = FirstGroupGrowth.bonusPhysicalAttack(liveRole, liveAttack);
        int liveHeroLevel = liveSnapshot == null ? 1 : Math.max(1, liveSnapshot.level());
        String condition = Language.getInstance().has(prefix + "limit")
                ? AbilityFormulaText.evaluate(SkillTooltipDescriptions.fieldText(skill, prefix + "limit", rank),
                        rank, liveHeroLevel, livePower, liveBonusPhysical)
                : "";
        boolean assigned = !skill.isPassive()
                && FirstGroupSkills.resolve(CharacterType.byId(skill.role()), skill.slot(), ranks) == skill;
        if (preview && assigned && data.training() && CombatHudSkillRules.learned(skill, paid, true))
            status += " · " + label("training_ready");

        var player = Minecraft.getInstance().player;
        var yike = !preview && skill.role().equals("yike") && player != null ? YikeClientState.get(player.getId()) : null;
        int recast = assigned && !preview ? CombatHudState.recastTicks(skill, yike, ControlStatusOverlay.current()) : 0;
        var shotForm = yike == null ? ShotForm.NORMAL : switch (yike.mode()) {
            case 1 -> ShotForm.FIXED;
            case 2 -> ShotForm.MOBILE;
            default -> ShotForm.NORMAL;
        };
        boolean shuo = !preview && !skill.isPassive() && skill.role().equals("shuo");
        String variant = "";
        if (recast > 0) variant = "recast";
        else if (shuo) variant = ClientDataHolder.syncedCounter("g1_shuo_drawn") > 0 ? "drawn" : "sheathed";
        String summary = variant.isEmpty() ? normal : text(prefix + variant);
        String costs = "", timer = "";
        var entries = new ArrayList<SkillTooltipDescriptions.MetricLine>();
        boolean hasDamage = false;
        if (skill instanceof RainbowShell && shotForm != ShotForm.NORMAL) {
            summary = label("mode" + yike.mode());
            costs = mana(skill, data, rank, preview);
            timer = label("next_shot", liveSeconds(yike.nextShot()));
            entries.add(new SkillTooltipDescriptions.MetricLine(
                    SkillTooltipDescriptions.MetricKind.STAT, label("shells", yike.shells()), ""));
            entries.add(new SkillTooltipDescriptions.MetricLine(
                    SkillTooltipDescriptions.MetricKind.STAT, SkillTooltipDescriptions.rainbowArtilleryLine(shotForm), ""));
        } else {
            String metricId = shuo ? id + "." + variant : id;
            if (recast > 0) {
                costs = label("second");
                timer = label("recast_time", liveSeconds(recast));
            } else if (!skill.isPassive()) {
                costs = mana(skill, data, rank, preview) + " · " + cooldown(skill, data, rank, preview);
                if (!preview && assigned && !(data.training() && data.noCooldown())) {
                    int remaining = ClientDataHolder.cooldownTicks(skill.slot());
                    if (remaining > 0) timer = label("left", liveSeconds(remaining));
                }
            }
            if (recast == 0 || shuo) {
                if (Language.getInstance().has(prefix + "fields")) {
                    String resolvedFields = AbilityFormulaText.evaluate(
                            SkillTooltipDescriptions.fieldText(skill, prefix + "fields", rank),
                            rank, liveHeroLevel, livePower, liveBonusPhysical);
                    for (String row : SkillTextFormatter.splitFieldRows(resolvedFields)) {
                        entries.add(new SkillTooltipDescriptions.MetricLine(
                                SkillTooltipDescriptions.MetricKind.STAT, row, ""));
                    }
                }
                if (skill instanceof RainbowShell) {
                    entries.add(new SkillTooltipDescriptions.MetricLine(
                            SkillTooltipDescriptions.MetricKind.STAT,
                            SkillTooltipDescriptions.rainbowArtilleryLine(ShotForm.FIXED), ""));
                    entries.add(new SkillTooltipDescriptions.MetricLine(
                            SkillTooltipDescriptions.MetricKind.STAT,
                            SkillTooltipDescriptions.rainbowArtilleryLine(ShotForm.MOBILE), ""));
                }
                var fields = METRICS.getOrDefault(metricId, List.of());
                for (int index = 0; index < fields.size(); index++) {
                    var metric = fields.get(index);
                    if (metric.damage != null) {
                        var entry = SkillTooltipDescriptions.hoverDamageEntry(skill, metric.damage, rank, liveSnapshot);
                        if (entry != null) {
                            entries.add(entry);
                            hasDamage = true;
                        }
                    } else if (metric.support != null) {
                        continue; // All support amounts are rendered from the combat definition below.
                    } else {
                        var args = metric.values.stream()
                                .map(values -> values.get(Math.clamp(rank - 1, 0, values.size() - 1))).toArray();
                        String primary = text("skill.myriad." + metricId + ".hover.stat" + index, args);
                        String growth = metricGrowthSuffix(metric.values, rank, skill.maxRank());
                        if (!primary.isEmpty()) {
                            entries.add(new SkillTooltipDescriptions.MetricLine(
                                    SkillTooltipDescriptions.MetricKind.STAT, primary, growth));
                        }
                    }
                }
                for (var amount : skill.supportAmounts()) {
                    if (skill.getId().equals("shuo_qiaofan") && variant.equals("drawn")) continue;
                    entries.add(SkillTooltipDescriptions.supportEntry(
                            amount, rank, skill.maxRank(), livePower, liveBonusPhysical));
                }
                for (int i = 0; i < skill.damageFormulas().size(); i++) {
                    final int index = i;
                    if (fields.stream().anyMatch(metric -> Objects.equals(metric.damage, index))) continue;
                    if (shuo && !combatFormSegment(skill.getId(), i, variant)) continue;
                    var entry = SkillTooltipDescriptions.hoverDamageEntry(skill, i, rank, liveSnapshot);
                    if (entry != null) {
                        entries.add(entry);
                        hasDamage = true;
                    }
                }
            }
        }
        List<String> metrics = entries.stream().map(SkillTooltipDescriptions.MetricLine::plainText).toList();
        return new SkillHoverDetails(SkillTooltipDescriptions.abilityName(skill), group, status, locked, summary,
                costs, timer, metrics, List.copyOf(entries), hasDamage, condition, summary.equals(normal) ? "" : normal);
    }

    private static boolean combatFormSegment(String id, int index, String variant) {
        boolean drawn = variant.equals("drawn");
        return switch (id) {
            case "shuo_nadao" -> drawn;
            case "shuo_qiaofan", "shuo_yishan", "shuo_duanliu", "shuo_wusheng", "shuo_canyue" -> drawn == (index == 0);
            default -> true;
        };
    }

    private static boolean currentWei(AbilitySkill skill, PlayerDataPayload data) {
        var twin = TwinClient.view();
        return skill.role().equals("huzuo") && skill.role().equals(data.characterId())
                && twin != null && twin.body() == 1;
    }

    private static float manaCost(AbilitySkill skill, PlayerDataPayload data, int rank) {
        return skill.role().equals("huzuo") ? TwinRules.cost(skill.index(), currentWei(skill, data)) : skill.manaCost(rank);
    }

    private static String mana(AbilitySkill skill, PlayerDataPayload data,int rank,boolean preview) {
        if (manaCost(skill, data, rank) == 0) return label("free");
        String cost = label("mana", AbilityFormulaText.amount(manaCost(skill, data, rank)));
        if (!preview && rank<skill.maxRank()) cost += " → " + AbilityFormulaText.amount(manaCost(skill, data, rank+1));
        if (data.training() && data.noMana()) return cost + " · " + label("train_mana");
        return cost;
    }

    private static String metricGrowthSuffix(List<List<String>> values, int rank, int maxRank) {
        if (maxRank <= 1) return "";
        var varying = values.stream()
                .filter(list -> list.size() > 1 && list.stream().distinct().count() > 1)
                .toList();
        if (varying.isEmpty()) return "";
        int effective = Math.clamp(Math.max(1, rank), 1, maxRank);
        if (effective >= maxRank) {
            String first = String.join("/", varying.stream().map(List::getFirst).toList());
            return text("screen.myriad.hover.growth_maxed", first);
        }
        String next = String.join("/", varying.stream()
                .map(list -> list.get(Math.clamp(effective, 0, list.size() - 1))).toList());
        String max = String.join("/", varying.stream().map(List::getLast).toList());
        if (effective == maxRank - 1 || next.equals(max)) {
            return text("screen.myriad.hover.metric_growth", next);
        }
        return text("screen.myriad.hover.metric_growth_max", next, max);
    }

    private static int effectiveCooldown(AbilitySkill skill, PlayerDataPayload data, int rank) {
        int ticks = currentWei(skill, data) && skill.index() >= 2 && skill.index() < 6
                ? TwinRules.weiCooldown(skill.index(), Math.max(1, rank))
                : skill instanceof RainbowShell shell ? shell.cooldownTicks(rank, false) : skill.getCooldownTicks(rank);
        if (skill.role().equals(data.characterId())) {
            double haste = AttributeSpecializations.skillHaste(data.buffs().getOrDefault("g1_attribute_cooldown", 0),
                    data.buffs().getOrDefault(AttributeSpecializations.COUNTER_PREFIX + "cooldown", 0));
            double reduction = ClientDataHolder.attrValue(ModAttributes.COOLDOWN_REDUCTION.value().getDescriptionId());
            ticks = AbilityRuntime.effectiveCooldownTicks(ticks, haste, reduction);
        }
        return ticks;
    }

    private static String cooldown(AbilitySkill skill, PlayerDataPayload data, int rank, boolean preview) {
        if (data.training() && data.noCooldown()) return label("train_cd");
        int ticks = effectiveCooldown(skill, data, rank);
        String value = label(preview ? "preview_cd" : "cd", seconds(ticks));
        if (rank < skill.maxRank()) {
            int nextTicks = effectiveCooldown(skill, data, rank + 1);
            int maxTicks = effectiveCooldown(skill, data, skill.maxRank());
            if (nextTicks != ticks) value += " → " + seconds(nextTicks);
            if (maxTicks != nextTicks && maxTicks != ticks) {
                value += label("cd_max", seconds(maxTicks));
            }
        }
        return value;
    }
}
