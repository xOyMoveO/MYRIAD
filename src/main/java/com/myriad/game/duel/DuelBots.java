package com.myriad.game.duel;

import com.myriad.character.AttributeSpecializations.Option;
import com.myriad.character.CharacterType;
import com.myriad.game.Faction;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.AiSeatController;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.ParticipantType;
import com.myriad.game.ai.engine.AiArenaNavGrid;
import com.myriad.game.ai.engine.AiDuelTactics;
import com.myriad.game.ai.engine.AiTacticalBrain;
import com.myriad.game.ai.tactics.AiBranches;
import com.myriad.game.ai.tactics.AiHeroCombatRouter;
import com.myriad.game.ai.tactics.AiProgressionManager;
import com.myriad.player.PlayerDataProvider;
import java.util.List;
import java.util.Set;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** The arena owns the only match slot. Keep one real AI identity across side changes. */
public final class DuelBots {
    private DuelBots() {}

    static ServerPlayer[] create(MinecraftServer server, DuelLobby.Ticket ticket) {
        var level=DuelArena.level(server);
        var match=Duels.matchId();
        ServerPlayer[] players=new ServerPlayer[2];
        var roster=new java.util.ArrayList<MatchSeat>();
        var reserved=new java.util.HashSet<java.util.UUID>();
        for (int i=0;i<2;i++) {
            var ai=ticket.bot(i);
            var side=i==0?Faction.GUARDIAN:Faction.DESTRUCTION;
            if (ai==null) {
                var id=i==0?ticket.first():ticket.second();
                var p=players[i]=server.getPlayerList().getPlayer(id);
                if (p==null || !reserved.add(id)) throw new IllegalArgumentException("Invalid opponent");
                roster.add(new MatchSeat(match,i,ParticipantType.HUMAN,id,p.getGameProfile().name(),
                        p.getName().getString(),side,"",null,AiStatAssist.NONE));
            } else {
                var id=AiMatchRuntime.generateUniqueAiUuid(server,reserved);
                reserved.add(id);
                roster.add(new MatchSeat(match,i,ParticipantType.AI,id,AiMatchRuntime.uniqueAiProfileName(match,i),
                        AiMatchRuntime.unlockedAiDisplayName(i+1),side,"",AiDifficulty.values()[ai.difficulty()],
                        new AiStatAssist(ai.damage(),ai.durability(),100)));
            }
        }
        if (players[0]!=null && players[1]!=null) return players;
        if (level==null || AiMatchRuntime.hasSeats()) throw new IllegalStateException("Arena occupied");
        AiMatchRuntime.registerSeats(match,roster);
        try {
            for (var seat:roster) if (seat.isAi()) AiMatchRuntime.setController(seat.playerId(),AiSeatController.IDLE);
            for (var ai:AiMatchRuntime.spawnAiHeroes(server,level,null,DuelArena.spawn(false))) players[ai.seatIndex()]=ai;
            return players;
        } catch (RuntimeException failure) {
            AiMatchRuntime.cleanup(server);
            throw failure;
        }
    }

    /** Called once after reveal and once for each subsequent preparation, including a replay. */
    public static DuelBuild prepare(ServerPlayer bot, CharacterType hero, CharacterType opponent) {
        var ai = (AiHeroPlayer) bot;
        var id = ai.getUUID();
        var previous = AiMatchRuntime.controller(id);
        var user = AiMatchRuntime.seats().get(1-ai.seatIndex());
        AiMatchRuntime.onSeatLocked(user.playerId(), opponent);
        AiMatchRuntime.onSeatLocked(id, hero);
        var seat = currentSide(ai);
        var last = previous instanceof AiTacticalBrain brain ? brain.duelTactics() : null;
        var tactics = new AiDuelTactics(seat.difficulty(), last);
        previous.onCleanup(ai, seat);
        ai.motion().clearLifeState();
        ai.aiConnection().clearWorldEffects();
        AiArenaNavGrid.clear();
        // Use the same policy instance and branch choices for both the loadout and combat.
        var route = new AiProgressionManager(hero, tactics.alternate(), AiBranches.duel(hero, opponent, tactics));
        var combat = new AiHeroCombatRouter(hero, route, null, null);
        var controller = new AiTacticalBrain(seat, seat.matchId().getLeastSignificantBits() ^ tactics.round())
                .withHeroPlugin(combat).withDuelTactics(tactics);
        AiMatchRuntime.setController(id, controller);
        controller.onSpawn(ai, seat);
        return fit(hero, opponent, tactics, route.build());
    }

    public static DuelBuild loadout(CharacterType hero, CharacterType opponent, AiDuelTactics tactics) {
        return loadout(hero, opponent, tactics, AiBranches.duel(hero, opponent, tactics));
    }

    public static DuelBuild loadout(CharacterType hero, CharacterType opponent, AiDuelTactics tactics,
                                    AiBranches picks) {
        return fit(hero, opponent, tactics, new AiProgressionManager(hero, tactics.alternate(), picks).build());
    }

    private static DuelBuild fit(CharacterType hero, CharacterType opponent, AiDuelTactics tactics,
                                 AiProgressionManager.HeroBuild policy) {
        int branches = AiBranches.of(policy).mask();
        int style = AiProgressionManager.standardStyle(hero, tactics.alternate(), policy);
        boolean twins = hero == CharacterType.HUZUO && tactics.difficulty() == AiDifficulty.HARD;
        boolean chase = twins && AiHeroPool.roleOf(opponent).isRanged() && !tactics.needMana();
        // Trick with Bridge still needs the ranged Q opener when closing on a kiting opponent.
        if (twins && branches == 1) style = chase ? 0 : 1;
        var plan = com.myriad.character.HeroProgression.plan(hero.getId(), style, true);
        int[] skills = new int[4];
        for (int i = 0; i < DuelBuild.LEVEL; i++)
            skills[com.myriad.character.BuildOrder.SLOTS.indexOf(plan.order().skills().charAt(i))]++;
        boolean adapt = tactics.difficulty() != AiDifficulty.EASY;
        boolean detector = adapt && AiHeroPool.isStealthHero(opponent);
        boolean magic = adapt && AiProgressionManager.expectsMagicDamage(opponent);
        // Reserve the belt before buying attributes. Pricing, upper bounds and rank gates
        // are enforced by exactly the same draft operations as for the human seat.
        int mana = AiHeroPool.roleOf(hero).isRanged() && hero != CharacterType.QINUO ? 1 : 0;
        if (tactics.needMana() && hero != CharacterType.FENJUE && hero != CharacterType.QINUO) mana = 1;
        int[] belt = {2 - mana, mana, 1, detector ? 0 : 1, detector ? 1 : 0};
        // One defense point and two haste points preserve the second Q cycle. Reprice with
        // the real belt, and keep the general allocator as a fallback if prices or gates change.
        if (branches == 0 && AiBranches.duelRelay(hero, opponent, tactics)) {
            var relay = DuelBuild.of(hero, branches, new int[]{5, 5, 2, 3}, new int[]{6, 0, 3, 1, 2, 0},
                    new int[]{Option.ARMOR_PIERCE.choice, 0, 0, 0, 0}, belt);
            if (relay != null && relay.pointsLeft() == 0) return relay;
        }
        if (twins && (branches <= 1 || branches == 7)) {
            boolean haste = !chase && (branches == 1 || tactics.needMana());
            var guard = twinGuard(branches, skills, belt, magic, chase, haste);
            if (guard != null) return guard;
        }
        var build = DuelBuild.of(hero, branches, skills, new int[6], new int[5], belt);
        if (build == null) throw new IllegalStateException("Illegal duel route for " + hero.getId());
        var priorities = policy.attributePriority();
        int damage = priorities.contains("wisdom") ? 1 : 0;
        int flex = tactics.rangedPressure() ? 5 : tactics.needMana() ? 4 : priorities.contains("speed") ? 2 : 4;
        boolean defensive = tactics.holdCenter() || tactics.rangedPressure() || adapt && AiHeroPool.roleOf(opponent).isDamageCarry();
        int primary = defensive ? 3 : damage;
        int secondary = defensive ? damage : 3;
        if (hero == CharacterType.JIE && !defensive) {
            secondary = plan.secondary();
            flex = secondary == 3 ? 4 : 3;
        }
        // Secure two specializations, then vary the fifth/sixth purchases by matchup.
        for (int index : new int[]{primary, secondary, flex}) {
            int count = index == flex ? 2 : 4;
            for (int i = 0; i < count; ++i) build = build.edit("attr+" + index);
        }
        // Reserve the matchup-specific fifth point before any general-purpose tail.
        build = build.edit("attr+" + primary);
        for (int i = 8; i < 12; i++) build = build.edit("attr+" + plan.order().attributeAt(i));
        for (int index : new int[]{primary, primary, secondary, flex, 5, 4, 2}) {
            build = build.edit("attr+" + index);
        }
        // Blessing never amplifies the caster's own healing or shields in a duel.
        int[] choices = {policy.strengthSpec().choice, Option.MAGIC_PIERCE.choice, policy.speedSpec().choice,
                adapt ? (magic ? 2 : 1) : policy.defenseSpec().choice, policy.cooldownSpec().choice};
        for (int i = 0; i < choices.length; ++i) {
            if (build.attribute(i) >= 4) build = build.edit("spec" + i + ":" + choices[i]);
        }
        return build.completed();
    }

    /** Reprice the protection plan after supplies. Keep both defense and strength specializations. */
    private static DuelBuild twinGuard(int branches, int[] skills, int[] belt, boolean magic,
                                       boolean chase, boolean haste) {
        int armor = magic ? Option.SPIRIT_ARMOR.choice : Option.STEELBONE.choice;
        int speed = chase ? Option.LIGHTFOOT.choice : Option.FLURRY.choice;
        for (int extra = 4; extra >= 3; extra--) {
            int[] points = {4, 0, haste ? 0 : extra, 4, haste ? extra : 0, 0};
            int[] specs = {Option.ARMOR_PIERCE.choice, 0, points[2] == 4 ? speed : 0, armor,
                    points[4] == 4 ? Option.COMBO.choice : 0};
            var guard = DuelBuild.of(CharacterType.HUZUO, branches, skills, points, specs, belt);
            if (guard != null && guard.pointsLeft() == 0) return guard;
        }
        return null;
    }

    public static void tick(ServerPlayer bot) {
        if (!(bot instanceof AiHeroPlayer ai) || !AiMatchRuntime.isRegisteredAi(ai)
                || !Duels.fighting() || Duels.frozen(ai.getUUID()) || !ai.isAlive() || ai.isSpectator()) return;
        var seat = currentSide(ai);
        long now = DuelClock.now(ai);
        AiArenaNavGrid.prewarm(ai.level(), now);
        var controller = AiMatchRuntime.controller(ai.getUUID());
        controller.tick(ai, seat, ai.motion(), AiActionGateway.INSTANCE, now);
        ai.tickAuthoritative(now);
    }

    private static MatchSeat currentSide(AiHeroPlayer ai) {
        var seat = AiMatchRuntime.seat(ai.getUUID());
        var faction = PlayerDataProvider.get(ai).getFaction();
        if (faction == null || faction == seat.faction()) return seat;
        AiMatchRuntime.swapDuelSides(ai);
        return AiMatchRuntime.seat(ai.getUUID());
    }

    public static void remove(ServerPlayer bot) {
        if (bot instanceof AiHeroPlayer ai && AiMatchRuntime.isRegisteredAi(ai)) {
            AiMatchRuntime.cleanup(ai.level().getServer());
        }
    }
}
