package com.myriad.game.match;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.myriad.character.*;
import com.myriad.game.ai.*;
import com.myriad.game.ai.engine.AiDuelTactics;
import com.myriad.game.ai.tactics.*;
import com.myriad.game.duel.*;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;

/** Test-source-only plans. A route is attached to a controller, never to a hero globally. */
public final class Experiment {
    private Experiment() {}
    public static final Gson JSON = new Gson();
    private static final Map<AiProgressionManager, BuildOrder> ORDERS = new WeakHashMap<>();

    public static BuildOrder order(AiProgressionManager route) { return ORDERS.get(route); }

    public static JsonObject input() {
        try {
            String file = System.getProperty("myriad.aiExperiment");
            if (file != null) return JSON.fromJson(Files.readString(Path.of(file)), JsonObject.class);
            // Standalone GameTest filters have no external manifest and must still run a real smoke case.
            var a = new Plan("chixiao","hard","main","policy",null,null,null);
            var b = new Plan("hanze","hard","auto","policy",null,null,null);
            var config = new JsonObject();
            config.addProperty("caseId","standalone");
            config.addProperty("seed",371);
            config.addProperty("swap",false);
            config.add("seats", JSON.toJsonTree(List.of(a,b)));
            config.add("actor", JSON.toJsonTree(a));
            config.addProperty("opponent",b.hero());
            config.addProperty("scene","moving");
            config.addProperty("level",12);
            config.addProperty("gold",5200);
            config.addProperty("distance",3.5);
            config.addProperty("ticks",80);
            return config;
        } catch (Exception e) { throw new IllegalArgumentException("Missing experiment input", e); }
    }

    public static void result(Object data) {
        var record = new JsonObject();
        record.addProperty("rulesSha256", System.getProperty("myriad.rulesSha256"));
        record.addProperty("caseId", input().get("caseId").getAsString());
        record.add("result", JSON.toJsonTree(data));
        System.out.println("[ai-experiment] " + record);
    }

    public record Plan(String hero, String tier, String build, String strategy, Integer mask,
                       BuildOrder order, Integer supply) {
        public Plan {
            if (!AiHeroPool.containsId(hero) || AiDifficulty.byId(tier) == null
                    || !List.of("auto","A","B","starter","main","signature").contains(build)
                    || !List.of("policy","poke").contains(strategy)
                    || mask != null && (mask < 0 || mask > 7)
                    || order != null && !order.valid()
                    || supply != null && (supply < 0 || supply >= 5)
                    || build.equals("auto") && (mask != null || order != null || supply != null))
                throw new IllegalArgumentException("Invalid experiment seat " + hero);
        }

        public CharacterType type() { return CharacterType.byId(hero); }
        public AiDifficulty difficulty() { return AiDifficulty.byId(tier); }
        public boolean automatic() { return build.equals("auto"); }
        private int style() { return List.of("starter","main","signature").indexOf(build); }

        public int branches() {
            if (mask != null) return mask;
            if (style() >= 0) return HeroProgression.plan(hero, style(), false).branches();
            return AiBranches.of(AiProgressionManager.buildFor(type(), build.equals("B"))).mask();
        }

        public BuildOrder path(boolean duel) {
            if (order != null) return order;
            return style() < 0 ? null : HeroProgression.plan(hero, style(), duel).order();
        }

        public AiProgressionManager route() {
            if (automatic()) throw new IllegalStateException("Autonomous routes use the native factory");
            var route = new AiProgressionManager(type(), build.equals("B"), AiBranches.fromMask(branches()));
            if (path(false) != null) ORDERS.put(route, path(false));
            return route;
        }

        public DuelBuild duel(CharacterType foe, AiDuelTactics tactics) {
            if (automatic()) return DuelBots.loadout(type(), foe, tactics);
            var path = path(true);
            if (path == null) {
                var draft = DuelBots.loadout(type(), foe, tactics, AiBranches.fromMask(branches()));
                if (supply != null) throw new IllegalArgumentException("Custom belt needs an ordered plan");
                return draft;
            }
            var base = HeroProgression.plan(hero, Math.max(0,style()), true);
            int[] ranks = new int[4];
            for (int i=0; i<DuelBuild.LEVEL; i++) ranks[BuildOrder.SLOTS.indexOf(path.skills().charAt(i))]++;
            return Objects.requireNonNull(DuelBuild.planned(type(), branches(), ranks, base.primary(), base.secondary(),
                    path, supply == null ? 0 : supply), "Illegal duel build");
        }
    }

    public static String nextSkill(PlayerData data, BuildOrder order, AiProgressionManager route) {
        var ids = route.build().legalSkillIds();
        int[] seen = new int[4];
        for (int i=0; i<data.getLevel(); i++) {
            int slot = BuildOrder.SLOTS.indexOf(order.skills().charAt(i));
            if (++seen[slot] > data.skillLevel(ids.get(slot + 1))) return ids.get(slot + 1);
        }
        return null;
    }

    /** Credit existing purchases by attribute; skip capped stats, never skip for lack of money. */
    public static String nextAttribute(PlayerData data, BuildOrder order) {
        var attrs = FirstGroupGrowth.ATTRIBUTES;
        int[] seen = new int[attrs.size()];
        int paid = attrs.stream().mapToInt(data::firstGroupAttribute).sum();
        int limit = order.purchases().length() + order.cycle().length() * (paid + 1);
        for (int i=0; i<limit; i++) {
            int idx = order.attributeAt(i);
            var key = attrs.get(idx);
            int rank = data.firstGroupAttribute(key);
            if (++seen[idx] > rank && FirstGroupGrowth.purchaseError(CharacterType.byId(data.getCharacterId()),
                    data.getLevel(), key, rank, Integer.MAX_VALUE, false, data.specialization(key),
                    FirstGroupGrowth.OPENING_MOVEMENT_SPEED_GAIN) == null) return key;
        }
        return null;
    }

    public static Map<String,Object> actual(ServerPlayer player) {
        var d = PlayerDataProvider.get(player);
        var attrs = FirstGroupGrowth.ATTRIBUTES;
        var result = new LinkedHashMap<String,Object>();
        result.put("hero",d.getCharacterId());
        result.put("level",d.getLevel());
        result.put("skills",d.getSkillLevels());
        result.put("attributes",attrs.stream().map(d::firstGroupAttribute).toList());
        result.put("choices",attrs.stream().map(d::specialization).toList());
        result.put("gold",d.getGold());
        return result;
    }
}
