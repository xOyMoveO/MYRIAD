package com.myriad.game.realm;

import com.myriad.Myriad;
import com.myriad.combat.effect.VanillaArrowTime;
import com.myriad.game.GameManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ThrowableProjectile;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;

/** Q70 layered sky gravity and Q71 90-second gravity tide (8s charge, 6s weightless, 3s settle).
 * Ground players walking beneath elevated spans stay at 100% gravity unless a full-stage tide hits.
 */
public final class SkyGravity {
    public static final int CYCLE = 1800;
    public static final int CHARGE_TICKS = 160;
    public static final int WEIGHTLESS_TICKS = 120;
    public static final int SETTLE_TICKS = 60;
    public static final int WINDOW = CHARGE_TICKS + WEIGHTLESS_TICKS + SETTLE_TICKS;
    public static final double WEIGHTLESS_FACTOR = 0.35;
    static final Identifier MODIFIER_ID = Identifier.fromNamespaceAndPath(Myriad.MODID, "sky_gravity");

    // The synced attribute distinguishes free travel from server-controlled glide and knockback.
    private static final Identifier CONTROLLED = Identifier.fromNamespaceAndPath(Myriad.MODID, "sky_gravity_controlled");

    public static boolean freeTravel(net.minecraft.world.entity.player.Player player) {
        var attr = player.getAttribute(Attributes.GRAVITY);
        return attr != null && attr.hasModifier(MODIFIER_ID);
    }

    public static double updraft(double vertical) {
        return vertical >= 0.18 ? vertical : Math.min(0.18, vertical + 0.045);
    }

    public enum Tier {
        GROUND(1.0),
        BRIDGE(0.9),
        ISLAND(0.8),
        TEMPLE(0.7);
        public final double factor;
        Tier(double factor) { this.factor = factor; }
    }

    public enum Tide { CALM, CHARGING, WEIGHTLESS, SETTLING }

    private static final class Entry {
        Tier tier = Tier.GROUND;
        double applied = 0.0;
    }

    private final Map<ServerPlayer, Entry> tracked = new IdentityHashMap<>();

    // Lock the launch surface. Moving the shooter after release must not steer a shot.
    private final Map<Projectile,Tier> ballistics=new IdentityHashMap<>();

    public static void launch(Entity entity,ServerLevel level) {
        if (!(entity instanceof Projectile shot) || shot.isNoGravity()
                || !(shot.getOwner() instanceof ServerPlayer player) || player.level()!=level) return;
        var sky=GameManager.skyBattle();
        if (sky==null || !sky.activeIn(level) || !GameManager.get().hasCurrentQueueSeat(player)) return;
        if (shot.getType()==EntityTypes.ARROW || shot.getType()==EntityTypes.SPECTRAL_ARROW
                || shot instanceof ThrowableProjectile && shot.getType().builtInRegistryHolder().key().identifier().getNamespace().equals("minecraft"))
            sky.trackBallistic(player,shot);
    }

    void track(ServerPlayer owner,Projectile shot,long tick) {
        var launch=sampleTier(owner.level(),owner,tier(owner),false);
        ballistics.put(shot,launch);
        VanillaArrowTime.gravity(shot,factor(tick,launch));
    }

    void updateShots(long tick,ServerLevel level) {
        ballistics.entrySet().removeIf(entry->{
            var shot=entry.getKey();
            if (shot.isRemoved()) return true;
            if (shot.level()!=level || shot.onGround()) {
                VanillaArrowTime.gravity(shot,1);
                return true;
            }
            VanillaArrowTime.gravity(shot,factor(tick,entry.getValue()));
            return false;
        });
    }

    public static Tide tide(long battleTick) {
        if (battleTick < SkyEncounter.AWAKEN) return Tide.CALM;
        long phase = (battleTick - SkyEncounter.AWAKEN) % CYCLE;
        if (phase < CHARGE_TICKS) return Tide.CHARGING;
        if (phase < CHARGE_TICKS + WEIGHTLESS_TICKS) return Tide.WEIGHTLESS;
        if (phase < WINDOW) return Tide.SETTLING;
        return Tide.CALM;
    }

    /** Remaining ticks in the active tide sub-phase, or 0 during CALM. */
    public static int tideRemaining(long battleTick) {
        if (battleTick < SkyEncounter.AWAKEN) return 0;
        long phase = (battleTick - SkyEncounter.AWAKEN) % CYCLE;
        if (phase < CHARGE_TICKS) return (int) (CHARGE_TICKS - phase);
        if (phase < CHARGE_TICKS + WEIGHTLESS_TICKS) return (int) (CHARGE_TICKS + WEIGHTLESS_TICKS - phase);
        if (phase < WINDOW) return (int) (WINDOW - phase);
        return 0;
    }

    public static boolean fallProtected(long battleTick) {
        return tide(battleTick) == Tide.SETTLING;
    }

    public static double factor(long battleTick, Tier tier) {
        var current = tide(battleTick);
        if (current == Tide.WEIGHTLESS) return WEIGHTLESS_FACTOR;
        if (current == Tide.SETTLING) {
            long phase = (battleTick - SkyEncounter.AWAKEN) % CYCLE;
            double progress = Math.clamp((phase - (CHARGE_TICKS + WEIGHTLESS_TICKS)) / (double) SETTLE_TICKS, 0.0, 1.0);
            return WEIGHTLESS_FACTOR + (tier.factor - WEIGHTLESS_FACTOR) * progress;
        }
        return tier.factor;
    }

    public Tier tier(ServerPlayer player) {
        var entry = tracked.get(player);
        return entry == null ? Tier.GROUND : entry.tier;
    }

    /** Observe the player's server-authorized supporting surface and update the transient gravity modifier. */
    void observe(ServerLevel level, ServerPlayer player, long battleTick,
                 boolean launched, boolean gliding, boolean forcedFall) {
        var entry = tracked.computeIfAbsent(player, ignored -> new Entry());
        entry.tier = sampleTier(level, player, entry.tier, launched);
        double targetFactor = factor(battleTick, entry.tier);
        double targetDelta = targetFactor - 1.0;
        applyModifier(player, entry, targetDelta, gliding || forcedFall);
        // Q71: Gentle updraft cushioning during weightless tide. Never set syncVelocity=true on human
        // ServerPlayers (whose server-side horizontal deltaMovement is 0), which would wipe client X/Z speed;
        // human clients apply the identical vertical cushion locally in LocalLeapTravelMixin.
        if (tide(battleTick) == Tide.WEIGHTLESS && !player.onGround() && !gliding && !forcedFall) {
            Vec3 v = player.getDeltaMovement();
            double nextY = updraft(v.y);
            if (nextY > v.y + 1e-4) {
                player.setDeltaMovement(v.x, nextY, v.z);
                if (player instanceof com.myriad.game.ai.AiHeroPlayer) player.syncVelocity = true;
            }
        }
    }

    private static Tier sampleTier(ServerLevel level, ServerPlayer player, Tier previous, boolean launched) {
        if (launched) {
            double y = player.getY();
            if (y >= 101.0) return Tier.TEMPLE;
            if (y >= 93.0) return Tier.ISLAND;
            return Tier.BRIDGE;
        }
        if (player.onGround()) {
            BlockPos below = BlockPos.containing(player.position().add(0, -0.05, 0));
            if (!RealmTerrain.supports(level, below)) return Tier.GROUND;
            double y = player.getY();
            if (y >= 101.0) return Tier.TEMPLE;
            if (y >= 93.0) return Tier.ISLAND;
            if (y >= 86.0) return Tier.BRIDGE;
            return Tier.GROUND;
        }
        // Airborne players retain their takeoff tier until landing or dropping back to ground altitude.
        return player.getY() < 85.0 ? Tier.GROUND : previous;
    }

    private static void applyModifier(ServerPlayer player, Entry entry, double targetDelta, boolean controlled) {
        var attr = player.getAttribute(Attributes.GRAVITY);
        if (attr == null) return;
        var id = controlled ? CONTROLLED : MODIFIER_ID;
        if (attr.hasModifier(id) && Math.abs(entry.applied - targetDelta) < 1e-4) return;
        removeModifiers(player);
        if (Math.abs(targetDelta) >= 1e-4)
            attr.addTransientModifier(new AttributeModifier(id, targetDelta, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        entry.applied = targetDelta;
    }

    private static void removeModifiers(ServerPlayer player) {
        var attr = player.getAttribute(Attributes.GRAVITY);
        if (attr == null) return;
        if (attr.hasModifier(MODIFIER_ID)) attr.removeModifier(MODIFIER_ID);
        if (attr.hasModifier(CONTROLLED)) attr.removeModifier(CONTROLLED);
    }

    public void clear(ServerPlayer player) {
        if (player == null) return;
        tracked.remove(player);
        removeModifiers(player);
    }

    public void clearAll() {
        tracked.keySet().forEach(SkyGravity::removeModifiers);
        tracked.clear();
        ballistics.keySet().forEach(shot->{ if (!shot.isRemoved()) VanillaArrowTime.gravity(shot,1); });
        ballistics.clear();
    }
}
