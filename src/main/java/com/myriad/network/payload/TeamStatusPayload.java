package com.myriad.network.payload;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.Skill;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.skills.fenjue.FurnaceHeat;
import com.myriad.character.skills.yike.PrismaticBeam;
import com.myriad.combat.effect.ControlStatusSystem;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.intro.Trial;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.TrainingMode;
import com.myriad.integration.RealmSession;
import com.myriad.network.BattleSnapshots;
import com.myriad.network.NetworkSetup;
import com.myriad.network.Packets;
import com.myriad.network.PayloadBuffers;
import com.myriad.network.payload.EnemyHealthPayload.Controls;
import com.myriad.network.payload.EnemyHealthPayload.Resource;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Ally-only team status snapshot for the top-left HUD. Never includes enemies or the receiver. */
public record TeamStatusPayload(long serverTick, List<Member> members) implements CustomPacketPayload {
    public enum UltState { LOCKED, READY, NO_MANA, COOLDOWN, ACTIVE }

    public static final int CONTROL_STUN = 1;
    public static final int CONTROL_SILENCE = 2;
    public static final int CONTROL_ROOT = 4;

    public record Member(
            UUID id,
            String name,
            String characterId,
            int level,
            float health,
            float maxHealth,
            float shield,
            Resource resource,
            float resourceValue,
            float resourceMax,
            String ultimateSkillId,
            UltState ultState,
            int ultCooldownTicks,
            int ultCooldownTotal,
            int ultActiveTicks,
            long respawnTick,
            boolean online,
            int controlFlags) {

        public long respawnSeconds(long currentServerTick) {
            return respawnTick < 0 ? 0 : 1 + (Math.max(1, respawnTick - currentServerTick) - 1) / 20;
        }

        public boolean isDead(long currentServerTick) {
            return (respawnTick >= 0 && respawnTick > currentServerTick) || (online && health <= 0F);
        }

        public float capacity() {
            return Math.max(1F, Math.max(maxHealth, health + shield));
        }

        private static Member read(FriendlyByteBuf buf) {
            return new Member(
                    buf.readUUID(),
                    buf.readUtf(),
                    buf.readUtf(),
                    buf.readVarInt(),
                    buf.readFloat(),
                    buf.readFloat(),
                    buf.readFloat(),
                    buf.readEnum(Resource.class),
                    buf.readFloat(),
                    buf.readFloat(),
                    buf.readUtf(),
                    buf.readEnum(UltState.class),
                    buf.readVarInt(),
                    buf.readVarInt(),
                    buf.readVarInt(),
                    buf.readLong(),
                    buf.readBoolean(),
                    buf.readUnsignedByte());
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeUUID(id);
            buf.writeUtf(name);
            buf.writeUtf(characterId);
            buf.writeVarInt(level);
            buf.writeFloat(health);
            buf.writeFloat(maxHealth);
            buf.writeFloat(shield);
            buf.writeEnum(resource);
            buf.writeFloat(resourceValue);
            buf.writeFloat(resourceMax);
            buf.writeUtf(ultimateSkillId);
            buf.writeEnum(ultState);
            buf.writeVarInt(ultCooldownTicks);
            buf.writeVarInt(ultCooldownTotal);
            buf.writeVarInt(ultActiveTicks);
            buf.writeLong(respawnTick);
            buf.writeBoolean(online);
            buf.writeByte(controlFlags);
        }
    }

    public static final Type<TeamStatusPayload> TYPE = new Type<>(Identifier.parse("myriad:team_status"));
    public static final StreamCodec<FriendlyByteBuf, TeamStatusPayload> CODEC = StreamCodec.ofMember(
            TeamStatusPayload::write,
            buf -> new TeamStatusPayload(buf.readLong(), PayloadBuffers.readList(buf, Member::read)));

    private static void write(TeamStatusPayload payload, FriendlyByteBuf buf) {
        buf.writeLong(payload.serverTick);
        PayloadBuffers.writeCollection(buf, payload.members, (out, member) -> member.write(out));
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void sync(MinecraftServer server) {
        GameManager gm = GameManager.get();
        long now = server.overworld().getGameTime();
        for (ServerPlayer viewer : server.getPlayerList().getPlayers()) {
            if (RealmSession.isManaged() && !RealmSession.isMember(viewer.getUUID())) continue;
            TeamStatusPayload packet = snapshotFor(server, gm, viewer, now);
            if (BattleSnapshots.of(viewer).sendTeam(packet, viewer.tickCount)) {
                Packets.sendToPlayer(viewer, packet);
            }
        }
    }

    public static TeamStatusPayload snapshotFor(MinecraftServer server, GameManager gm, ServerPlayer viewer, long now) {
        if (viewer == null || gm == null || !ModState.isActiveFor(viewer) || TrainingGround.isTraining(viewer)) {
            return new TeamStatusPayload(now, List.of());
        }
        if (Trial.active(server)) {
            if (!Trial.owns(viewer) || !Trial.mapMember(viewer)) return new TeamStatusPayload(now, List.of());
            var escort = viewer.level().players().stream().filter(p -> p != viewer && Trial.mapMember(p)
                    && gm.factionOf(p) == gm.factionOf(viewer)).map(p -> sampleOnline(p, gm, now)).toList();
            return new TeamStatusPayload(now, escort);
        }
        GameManager.Phase phase = gm.getPhase();
        if (phase != GameManager.Phase.PLAYING && phase != GameManager.Phase.PICKING) {
            return new TeamStatusPayload(now, List.of());
        }
        Faction myFaction = gm.factionOf(viewer);
        if (myFaction == null && gm.isQueuedMatch()) {
            myFaction = gm.queueFaction(viewer.getUUID());
        }
        if (myFaction == null) {
            return new TeamStatusPayload(now, List.of());
        }

        List<Member> members = new ArrayList<>();
        if (gm.isQueuedMatch()) {
            if (!gm.isParticipant(viewer.getUUID())) {
                return new TeamStatusPayload(now, List.of());
            }
            for (UUID id : gm.queuePickOrder()) {
                if (id.equals(viewer.getUUID())) continue;
                if (gm.queueFaction(id) != myFaction) continue;
                ServerPlayer online = com.myriad.game.ai.AiMatchRuntime.resolveHero(server, id);
                if (online != null) {
                    members.add(sampleOnline(online, gm, now));
                } else {
                    members.add(sampleOffline(id, gm.queueName(id), gm.queuePickedRole(id), offlineRespawnTick(gm, id, now)));
                }
            }
        } else {
            Faction allyFaction = myFaction;
            List<ServerPlayer> teammates = server.getPlayerList().getPlayers().stream()
                    .filter(p -> !p.getUUID().equals(viewer.getUUID()))
                    .filter(ModState::isActiveFor)
                    .filter(p -> !TrainingGround.isTraining(p))
                    .filter(p -> gm.factionOf(p) == allyFaction)
                    .sorted(Comparator.comparing(p -> p.getName().getString()))
                    .toList();
            for (ServerPlayer mate : teammates) {
                members.add(sampleOnline(mate, gm, now));
            }
        }
        return new TeamStatusPayload(now, List.copyOf(members));
    }

    private static Member sampleOnline(ServerPlayer target, GameManager gm, long now) {
        PlayerData data = PlayerDataProvider.get(target);
        String roleId = data == null || data.getCharacterId() == null ? "" : data.getCharacterId();
        int level = data == null ? 1 : Math.max(1, data.getLevel());
        long respawn = respawnTick(gm, target.getUUID());
        boolean dead = (respawn >= 0 && respawn > now) || !target.isAlive() || target.isSpectator();
        float maxHealth = data == null ? Math.max(1F, target.getMaxHealth()) : Math.max(1F, data.getModMaxHealth());
        float health = dead ? 0F : Math.max(0F, target.getHealth());
        float shield = dead ? 0F : Math.max(0F, ModShieldSystem.displayValue(target));

        boolean selected = FirstGroupSkills.active(roleId);
        boolean heat = "fenjue".equals(roleId);
        double maxMana = selected ? target.getAttributeValue(ModAttributes.MAX_MANA) : 0.0;
        Resource resource = heat
                ? (FurnaceHeat.isOverheated(target) ? Resource.OVERHEAT : Resource.HEAT)
                : (maxMana > 0 ? Resource.MANA : Resource.NONE);
        float resourceValue = dead ? 0F : heat
                ? Math.clamp(FurnaceHeat.heat(target), 0, 100)
                : (data == null ? 0F : Math.max(0F, data.getMana()));
        float resourceMax = heat ? 100F : (float) Math.max(0.0, maxMana);

        UltSample ult = sampleUltimate(target, data, roleId);
        Controls controls = dead ? Controls.NONE : ControlStatusSystem.controls(target);
        int controlFlags = (controls.stun() > 0 ? CONTROL_STUN : 0)
                | (controls.silence() > 0 ? CONTROL_SILENCE : 0)
                | (controls.root() > 0 ? CONTROL_ROOT : 0);

        return new Member(
                target.getUUID(),
                target.getName().getString(),
                roleId,
                level,
                health,
                maxHealth,
                shield,
                resource,
                resourceValue,
                resourceMax,
                ult.skillId,
                ult.state,
                ult.cooldownTicks,
                ult.cooldownTotal,
                ult.activeTicks,
                respawn,
                true,
                controlFlags);
    }

    private static Member sampleOffline(UUID id, String name, String roleId, long respawnTick) {
        return new Member(
                id,
                name == null ? "" : name,
                roleId == null ? "" : roleId,
                0,
                0F,
                1F,
                0F,
                Resource.NONE,
                0F,
                0F,
                "",
                UltState.LOCKED,
                0,
                0,
                0,
                respawnTick,
                false,
                0);
    }

    public record UltSample(String skillId, UltState state, int cooldownTicks, int cooldownTotal, int activeTicks) {}

    public static UltSample sampleUltimate(ServerPlayer target, PlayerData data, String roleId) {
        if (data == null || roleId.isEmpty()) {
            return new UltSample("", UltState.LOCKED, 0, 0, 0);
        }
        CharacterType type = CharacterType.byId(roleId);
        Skill raw = type == null ? null : FirstGroupSkills.resolve(type, CharacterType.SLOT_R, data.getSkillLevels());
        if (!(raw instanceof AbilitySkill ability)) {
            return new UltSample("", UltState.LOCKED, 0, 0, 0);
        }
        String skillId = ability.getId();
        int rank = data.skillLevel(skillId);
        boolean training = TrainingMode.isEnabled(target);
        boolean learned = rank > 0 || ability.baseAvailable() || training;
        if (!learned) {
            return new UltSample(skillId, UltState.LOCKED, 0, 0, 0);
        }
        int activeTicks = ultimateActiveTicks(target, data, skillId);
        int cdTicks = TrainingMode.isNoCooldown(target) ? 0 : Math.max(0, NetworkSetup.cooldownOf(data, CharacterType.SLOT_R));
        int cdTotal = Math.max(cdTicks, ability.getCooldownTicks(Math.max(1, rank)));
        boolean unlimitedMana = training && TrainingMode.isNoMana(target);
        boolean enoughMana = unlimitedMana || activeTicks > 0 || data.getMana() >= ability.manaCost(Math.max(1, rank));

        if (activeTicks > 0) {
            return new UltSample(skillId, UltState.ACTIVE, cdTicks, cdTotal, activeTicks);
        }
        if (cdTicks > 0) {
            return new UltSample(skillId, UltState.COOLDOWN, cdTicks, cdTotal, 0);
        }
        if (!enoughMana) {
            return new UltSample(skillId, UltState.NO_MANA, 0, cdTotal, 0);
        }
        return new UltSample(skillId, UltState.READY, 0, cdTotal, 0);
    }

    private static int ultimateActiveTicks(ServerPlayer target, PlayerData data, String skillId) {
        int ticks = Math.max(0, data.getBuff(skillId + "_recast"));
        if ("keheng_suixing".equals(skillId)) {
            ticks = Math.max(ticks, data.getBuff("g1_keheng_follow"));
        } else if ("yike_prismatic_beam".equals(skillId)) {
            ticks = Math.max(ticks, PrismaticBeam.remaining(target));
        }
        return ticks;
    }

    private static long offlineRespawnTick(GameManager gm, UUID id, long now) {
        long deadline = respawnTick(gm, id);
        return deadline > now ? deadline : -1;
    }

    private static long respawnTick(GameManager gm, UUID id) {
        return gm != null && gm.getPhase() == GameManager.Phase.PLAYING && gm.isParticipant(id)
                ? HeroRespawnSystem.deadline(id) : -1;
    }
}
