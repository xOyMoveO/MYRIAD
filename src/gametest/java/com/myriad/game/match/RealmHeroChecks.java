package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityTargeting;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.skills.chixiao.ChixiaoValor;
import com.myriad.character.skills.fenjue.FurnaceHeat;
import com.myriad.character.skills.hanze.IceBarriers;
import com.myriad.character.skills.huzuo.TwinRules;
import com.myriad.character.skills.huzuo.TwinState;
import com.myriad.character.skills.jie.JieState;
import com.myriad.character.skills.keheng.DelayedNeedleSkill;
import com.myriad.character.skills.keheng.KehengTimeFields;
import com.myriad.character.skills.lingyuan.EmbeddedSwords;
import com.myriad.character.skills.qinuo.OrbitDevices;
import com.myriad.character.skills.qinuo.QinuoState;
import com.myriad.character.skills.rivet.RivetBarricades;
import com.myriad.character.skills.rivet.TacticalAnchor;
import com.myriad.character.skills.yike.YikeStance;
import com.myriad.character.skills.yingxiao.ShadowClones;
import com.myriad.combat.SkillTargets;
import com.myriad.combat.effect.DeathRecaps;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.combat.effect.WindWallSystem;
import com.myriad.game.GameManager;
import com.myriad.game.arena.CloudforgeLayout;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.realm.RealmTerrain;
import com.myriad.game.realm.SkyGarden;
import com.myriad.game.realm.worlds.RealmScene.Site;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.NetworkSetup;
import com.myriad.network.payload.QinuoInputPayload;
import com.myriad.network.payload.RivetInputPayload;
import com.myriad.network.payload.TwinInputPayload;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModItems;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/**
 * P0-18. Two idle opposing fixture seats, with each world physically installed.
 * Script hero selection, rank, facing and isolated combat ticks. Exercise registered C2S
 * receivers and the real abilities. On a separate fresh role, drive a world-specific
 * interaction. No concurrent casts, actual client rendering or live role swaps.
 */
final class RealmHeroChecks {
    private final ArenaFixtureChecks.Suite suite;
    private final ServerPlayer actor;
    private final ServerPlayer enemy;
    private final Vec3 center;
    private final Vec3 start;
    private final String context;

    private RealmHeroChecks(ArenaFixtureChecks.Suite suite, String world, boolean cherry, long seed) {
        this.suite = suite;
        actor = suite.players.getFirst();
        enemy = suite.opponent(actor);
        center = cherry ? SkyGarden.ALTAR : new Vec3(.5, 103, .5);
        start = center.add(-3, 0, 0);
        context = "map=" + (cherry ? "cherry" : "cloudforge") + " world=" + world
                + " seed=" + seed + " center=" + center;
    }

    static void run(ArenaFixtureChecks.Suite suite, String world, boolean cherry, long seed) {
        if (!world.equals("SKY_CITY")) throw new IllegalArgumentException("Missing installed site");
        new RealmHeroChecks(suite, world, cherry, seed).matrix(world,cherry,null);
    }

    static void run(ArenaFixtureChecks.Suite suite, String world, Site site) {
        new RealmHeroChecks(suite,world,site.cherry(),site.seed()).matrix(world,site.cherry(),site);
    }

    static void ferry(ArenaFixtureChecks.Suite suite,com.myriad.game.realm.SkyCity city) {
        var test=new RealmHeroChecks(suite,"SKY_CITY",false,427);
        for (var arm:HumanoidArm.values()) test.movingGun(city,arm);
    }

    private void movingGun(com.myriad.game.realm.SkyCity city,HumanoidArm arm) {
        var ship=city.ferries().getFirst();
        long original=actor.level().getGameTime();
        var first=new Seat(actor);
        var second=new Seat(enemy);
        var feet=new Vec3(-1.2,0,0);
        var point=new Vec3(1,0,0);
        try {
            prepare(actor,"qinuo",ship.world(feet),-90,arm);
            prepare(enemy,"tianxing",ship.world(new Vec3(0,0,1.4)),90,arm);
            check(ship.board(actor) && ship.board(enemy),"seat two heroes on a live deck");
            learn(actor,3);
            learn(actor,5);
            var edge=ship.world(new Vec3(-1,0,2));
            check(AbilityTargeting.legalGround(actor,edge,12,true),"edge physically accessible");
            aim(edge);
            AbilityRuntime.tick(actor);
            var seq=QinuoState.spectatorView(actor).sequence();
            suite.receive(actor,new QinuoInputPayload(seq,1));
            suite.receive(actor,new QinuoInputPayload(seq,6));
            advance(12);
            check(QinuoState.spectatorView(actor).charges()==2,"unsupported outer gun consumed a charge");
            aim(ship.world(point));
            seq=QinuoState.spectatorView(actor).sequence();
            suite.receive(actor,new QinuoInputPayload(seq,1));
            suite.receive(actor,new QinuoInputPayload(seq,6));
            for (int i=0;i<65;i++) {
                check(city.advance(ship.tick()+1),"deck movement");
                advance(1);
                if (i<12) continue;
                var gun=ship.world(point).add(0,1,0);
                var view=QinuoState.spectatorView(actor);
                check(view.gun()!=0 && view.charges()==1 && actor.position().distanceToSqr(ship.world(feet))<1e-6,
                        "moving platform deployment "+i+" at "+gun+" view="+view);
                check(OrbitDevices.segment(enemy,enemy.getEyePosition(),gun,0,0,null,false)!=null,
                        "moving gun contact "+i);
                if (i==12) {
                    aim(gun);
                    suite.receive(actor,new QinuoInputPayload(view.sequence(),2));
                } else check(view.remote() && view.eye().distanceToSqr(gun)<.01 && QinuoState.bodyLocked(actor),
                        "relative remote eye "+i+" expected "+gun+" got "+view.eye());
            }
            var link=QinuoState.spectatorView(actor);
            suite.receive(actor,new QinuoInputPayload(link.sequence(),2));
            check(!QinuoState.bodyLocked(actor),"remote release");
            var impulse=new Vec3(.18,.32,-.25);
            enemy.setDeltaMovement(impulse);
            var previous=ship.world(Vec3.ZERO);
            check(city.advance(ship.tick()+1),"knockback departure");
            var velocity=impulse.add(ship.world(Vec3.ZERO).subtract(previous));
            check(!ship.riding(enemy) && velocity.distanceToSqr(enemy.getDeltaMovement())<1e-8
                    && city.advance(ship.tick()+1) && velocity.distanceToSqr(enemy.getDeltaMovement())<1e-8,
                    "knockback inherits velocity exactly once");
            Myriad.LOGGER.info("[realm-shuttle] arm={} deck tick={} moving gun contact, remote eye and push",arm,ship.tick());
        } finally {
            ship.disconnect(actor);
            ship.disconnect(enemy);
            clear(actor);
            clear(enemy);
            suite.clock(original);
            try { first.restore(); } finally { second.restore(); }
        }
    }

    private void matrix(String world,boolean cherry,Site site) {
        var level = actor.level();
        var floor = BlockPos.containing(center).below();
        check(RealmTerrain.supports(level, floor) && !RealmTerrain.supports(level, floor.above()),
                "installed platform only");
        if (!cherry) {
            check(GameManager.cloudforgeEvents() != null && CloudforgeLayout.landing(actor, center)
                    && CloudforgeLayout.landing(actor, center.add(0, .025, 0))
                    && !CloudforgeLayout.landing(actor, center.add(0, .25, 0))
                    && !CloudforgeLayout.landing(actor, center.add(0, 1, 0)), "CF-1 off-map landing boundary");
        }
        check(AbilityRuntime.valid(actor) && AbilityRuntime.valid(enemy) && SkillTargets.enemy(actor, enemy)
                && !TrainingMode.isEnabled(actor) && !TrainingMode.isEnabled(enemy), "two opposing PLAYING seats");
        long original = level.getGameTime();
        var first = new Seat(actor);
        var second = new Seat(enemy);
        int count = 0;
        var report = new StringBuilder();
        var roles = new StringBuilder();
        var failures = new java.util.ArrayList<AssertionError>();
        try {
            for (String id : CharacterType.ids()) {
                int index = switch (id) {
                    case "fenjue", "chixiao", "shuo", "luoxia", "yinzhe" -> 2;
                    case "hanze", "qinuo", "rivet", "jie", "huzuo" -> 3;
                    case "tianxing", "sulan", "qingluo", "yunsheng", "keheng", "yike", "cendu" -> 4;
                    case "yingxiao", "xuanchen", "lingyuan" -> 5;
                    default -> throw new AssertionError("Missing realm scenario " + id);
                };
                var skill = FirstGroupSkills.node(id, index);
                for (HumanoidArm arm : HumanoidArm.values()) {
                    try {
                        try {
                            sample(id, index, arm);
                            clear(actor);
                            clear(enemy);
                            prepare(actor,id,start,-90,arm);
                            prepare(enemy,id.equals("tianxing")?"chixiao":"tianxing",center.add(5,0,0),90,arm);
                            RealmHeroActionChecks.run(suite,world,site,actor,enemy);
                        } finally {
                            clear(actor);
                            clear(enemy);
                        }
                        check(TwinState.actors(actor).isEmpty() && !JieState.isolated(actor)
                                && QinuoState.spectatorView(actor) == null && !YikeStance.active(actor)
                                && !YikeStance.active(enemy) && !IceBarriers.hasWall(actor)
                                && RivetBarricades.active(actor) == null && rate(enemy) == 1,
                                "actor state after cleanup");
                        count++;
                    } catch (RuntimeException | AssertionError ex) {
                        var failure = new AssertionError(context + " hero=" + id + " hand=" + arm + " skill="
                                + skill.getId() + " tick=" + level.getGameTime() + " at=" + actor.position()
                                + " enemy=" + enemy.position() + " cause=" + ex, ex);
                        Myriad.LOGGER.error("[realmfall-role-failure] {}",failure.getMessage());
                        failures.add(failure);
                    }
                }
                roles.append(' ').append(id).append('=').append(skill.getId());
                report.append(' ').append(skill.getId());
            }
        } finally {
            suite.clock(original);
            try { first.restore(); } finally { second.restore(); }
        }
        if (!failures.isEmpty()) {
            var firstFailure = failures.removeFirst();
            failures.forEach(firstFailure::addSuppressed);
            throw firstFailure;
        }
        check(count == 40, "expected 20 heroes and both main arms");
        Myriad.LOGGER.info("[realmfall-actions] {} LEFT+RIGHT cases={} actionSeed={} passed{}",
                context,count,world.equals("convergence")?451:site==null?427:site.seed(),roles);
        Myriad.LOGGER.info("[realmfall-heroes] {} LEFT+RIGHT cases={} C2S primary skills{}",
                context, count, report);
    }

    private void sample(String id, int index, HumanoidArm arm) {
        // The target owns a real opposing hero. The time scenario uses its artillery windup.
        prepare(enemy, id.equals("keheng") ? "yike" : id.equals("tianxing") ? "chixiao" : "tianxing",
                center.add(id.equals("yinzhe") ? .8 : 2, 0, 0), 90, arm);
        prepare(actor, id, start, -90, arm);
        var data = PlayerDataProvider.get(actor);
        var skill = FirstGroupSkills.node(id, index);
        learn(actor, index);
        if (id.equals("qinuo")) learn(actor, 5);
        if (id.equals("yike") || id.equals("keheng")) learn(actor, 2);
        if (id.equals("keheng")) { learn(enemy, 2); learn(enemy, 4); }
        check(AbilityTargeting.canStand(actor, start) && AbilityTargeting.canStand(enemy, enemy.position())
                && AbilityTargeting.canStand(actor, center), "platform clearance");
        if (skill.needsPoint() || id.equals("qinuo") || id.equals("rivet")) aim(center);
        else aim(enemy.getBoundingBox().getCenter());
        AbilityRuntime.tick(actor);
        check(actor.getMainArm() == arm && actor.getMainHandItem().is(ModItems.initialWeaponItem(id)),
                "main arm and role weapon");
        float mana = data.getMana();
        int token = AbilityRuntime.castToken(actor);
        switch (id) {
            case "qinuo" -> {
                var seq = QinuoState.spectatorView(actor).sequence();
                suite.receive(actor, new QinuoInputPayload(seq, 1));
                check(AbilityRuntime.castToken(actor) == token, "deployment waits for release");
                suite.receive(actor, new QinuoInputPayload(seq, 6));
            }
            case "huzuo" -> twinInput(1, skill.slot());
            case "rivet" -> suite.receive(actor, new RivetInputPayload(RivetInputPayload.Action.DEPLOY_W, 0f));
            default -> cast(actor, skill.slot());
        }
        if (skill.needsPoint()) {
            check(data.getPlacementType() == 100 + index && data.getMana() == mana
                    && AbilityRuntime.castToken(actor) == token, "unpaid selection");
            suite.receive(actor, new NetworkSetup.ConfirmPlacementPayload());
        }
        check(AbilityRuntime.castToken(actor) > token && data.getPlacementType() == 0, "input accepted");
        advance(skill.commitWindupTicks(actor));
        check(id.equals("qinuo") || data.getCooldown(skill.getId()) > 0 || data.getMana() < mana,
                "skill committed");
        switch (id) {
            case "yingxiao" -> {
                advance(5);
                check(ShadowClones.count(actor) == 1 && actor.distanceToSqr(center) < .1, "dash and clone");
            }
            case "tianxing" -> check(data.getBuff("g1_guard15") > 0, "thunder guard");
            case "fenjue" -> check(FurnaceHeat.heat(actor) > 0, "flame slash heat");
            case "xuanchen", "qingluo", "yunsheng" -> {
                if (id.equals("xuanchen")) advance(11);
                check(ModShieldSystem.value(actor) > 0 && ModShieldSystem.value(enemy) == 0, "field shield");
            }
            case "sulan" -> {
                advance(10);
                check(WindWallSystem.firstEnemyHit(enemy, enemy.getEyePosition(), actor.getEyePosition()) != null
                        && WindWallSystem.firstEnemyHit(actor, actor.getEyePosition(), enemy.getEyePosition()) == null,
                        "enemy projectile path only");
            }
            case "lingyuan" -> check(EmbeddedSwords.count(actor) >= 2, "working sword array");
            case "hanze" -> check(IceBarriers.hasWall(actor)
                    && IceBarriers.blocksDash(enemy, enemy.position(), start)
                    && !IceBarriers.blocksDash(actor, start, enemy.position()), "ice wall traversal");
            case "chixiao" -> {
                advance(5);
                check(ChixiaoValor.valor(actor) > 0 && enemy.getHealth() < enemy.getMaxHealth(), "cleave hit and valor");
            }
            case "shuo" -> {
                advance(7);
                check(actor.getX() < start.x - 2 && AbilityTargeting.supported(actor, actor.position()), "retreat");
            }
            case "qinuo" -> turret();
            case "keheng" -> timeField();
            case "yike" -> {
                check(YikeStance.active(actor) && YikeStance.shots(actor) == 5, "fixed artillery");
                advance(2);
                cast(actor, 0);
                advance(6);
                check(YikeStance.shots(actor) == 4, "one shell spent");
            }
            case "rivet" -> check(TacticalAnchor.anchor(actor) != null && RivetBarricades.active(actor) != null
                    && RivetBarricades.blocksDash(enemy, enemy.position(), start)
                    && !RivetBarricades.blocksDash(actor, start, enemy.position()), "barricade traversal");
            case "luoxia" -> {
                advance(8);
                check(data.getBuff("g1_luoxia_dusk_mark") > 0, "arrow applied a mark");
            }
            case "cendu" -> check(data.getBuff("g1_cendu_guard") > 0, "spear guard");
            case "jie" -> {
                advance(7);
                check(JieState.isolated(actor) && !SkillTargets.enemy(enemy, actor), "rift isolation");
                cast(actor, 1);
                advance(9);
                check(!JieState.isolated(actor) && SkillTargets.enemy(enemy, actor)
                        && data.getCooldown(skill.getId()) > 0 && actor.distanceToSqr(start) < .01,
                        "rift return to platform");
            }
            case "yinzhe" -> check(data.getBuff("yz_chain") > 0, "second strike available");
            case "huzuo" -> twins();
            default -> throw new AssertionError("No result check " + id);
        }
        check(actor.isAlive() && enemy.isAlive() && actor.getMainArm() == arm, "surviving seats and main arm");
    }

    private void turret() {
        advance(12);
        var placed = QinuoState.spectatorView(actor);
        var gun = center.add(0, 1, 0);
        check(placed.gun() != 0 && placed.charges() == 1
                && OrbitDevices.segment(enemy, enemy.getEyePosition(), gun, 0, 0, null, false) != null,
                "deployed gun can be targeted");
        aim(gun);
        suite.receive(actor, new QinuoInputPayload(placed.sequence(), 2));
        var link = QinuoState.spectatorView(actor);
        check(link.remote() && QinuoState.bodyLocked(actor) && actor.distanceToSqr(start) < .01
                && link.eye().distanceToSqr(gun) < .01, "camera at gun, body stays");
        suite.receive(actor, new QinuoInputPayload(link.sequence(), 2));
        check(!QinuoState.bodyLocked(actor), "return from gun");
    }

    private void twins() {
        var bodies = TwinState.actors(actor);
        check(bodies.size() == 2 && bodies.stream().filter(TwinState::isPartner).count() == 1,
                "partner and paper");
        var partner = bodies.stream().filter(TwinState::isPartner).findFirst().orElseThrow();
        var to = partner.position();
        var view = TwinState.spectatorView(actor);
        twinInput(2, 4);
        twinInput(3, TwinRules.TAP);
        advance(2);
        check(actor.distanceToSqr(start) < .01 && partner.distanceToSqr(to) < .01, "no partial switch");
        advance(1);
        var after = TwinState.spectatorView(actor);
        check(after.sequence() != view.sequence() && after.body() != view.body()
                && actor.distanceToSqr(to) < .01 && partner.distanceToSqr(start) < .01, "atomic switch");
    }

    private void timeField() {
        // E now performs six cuts. Its initial hit was made via the registered C2S handler.
        float opening=enemy.getHealth();
        advance(16);
        check(enemy.getHealth()<opening && rate(enemy)==1, "sequence finishes without a legacy field");
        aim(enemy.getBoundingBox().getCenter());
        enemy.damageCooldownTime=0;
        int token=AbilityRuntime.castToken(actor);
        cast(actor,0);
        check(AbilityRuntime.castToken(actor)>token,"time strip input");
        advance(DelayedNeedleSkill.WINDUP_TICKS-1);
        check(rate(enemy)==1,"no slow before sector release");
        advance(1);
        double needle=DelayedNeedleSkill.actionRate(1);
        check(rate(enemy)==needle && rate(actor)==1,"sector only slows the enemy");
        cast(enemy,2);
        advance(9);
        check(!YikeStance.active(enemy) && AbilityRuntime.winding(enemy)!=null,"deployment slowed");
        // Fixed artillery requires the whole deployment at the original position.
        advance(13);
        check(!YikeStance.active(enemy) && AbilityRuntime.winding(enemy)!=null,"8.8 work ticks");
        advance(1);
        check(YikeStance.active(enemy) && rate(enemy)==needle,
                "stationary deployment after 9 action ticks, rate="+rate(enemy));
        // An explicit fixture source tests priority without attributing a removed field to E.
        var source=AbilityRuntime.context(actor,FirstGroupSkills.node("keheng",7));
        KehengTimeFields.ground(source,center,3.5,1,6,.25,0,0);
        advance(1);
        check(rate(enemy)==.25 && rate(actor)==1,"strongest source inside");
        enemy.setPos(center.add(5,0,0));
        advance(1);
        check(rate(enemy)==needle,"needle remains outside");
        advance(4);
        check(rate(enemy)==needle,"final tick outside, rate="+rate(enemy));
        advance(1);
        check(rate(enemy)==1,"time strip expires on the world clock");
    }

    private static double rate(ServerPlayer p) {
        return ActionTime.multiplier(p.getUUID(), p.level().getGameTime());
    }

    private void twinInput(int serial, int key) {
        suite.receive(actor, new TwinInputPayload(TwinState.spectatorView(actor).sequence(), serial, key, false));
    }

    private void cast(ServerPlayer p, int slot) {
        suite.receive(p, new NetworkSetup.CastSkillPayload(slot, 0, 0));
    }

    private void advance(int ticks) {
        for (int i = 0; i < ticks; i++) {
            suite.clock(actor.level().getGameTime() + 1);
            // The fixture has no client to integrate the motion payload. Apply the exact
            // server impulse through vanilla collision, before the next dash sweep samples it.
            if (AbilityRuntime.moving(actor))
                actor.move(net.minecraft.world.entity.MoverType.SELF, actor.getDeltaMovement());
            AbilityRuntime.tick(actor);
            if ("keheng".equals(PlayerDataProvider.get(actor).getCharacterId())) {
                KehengTimeFields.tick(actor.level());
                AbilityRuntime.tick(enemy);
            }
            WindWallSystem.tick(actor, PlayerDataProvider.get(actor));
        }
    }

    private void aim(Vec3 at) {
        var v = at.subtract(actor.getEyePosition());
        actor.setYRot((float)Math.toDegrees(Math.atan2(-v.x, v.z)));
        actor.setXRot((float)-Math.toDegrees(Math.atan2(v.y, v.horizontalDistance())));
    }

    private static void learn(ServerPlayer p, int index) {
        var data = PlayerDataProvider.get(p);
        data.setSkillLevel(FirstGroupSkills.node(data.getCharacterId(), index).getId(), 1);
    }

    private static void prepare(ServerPlayer p, String id, Vec3 at, float yaw, HumanoidArm arm) {
        var data = new PlayerData();
        // Keep the locked test seat. A new role's inventory alone is not a valid match identity.
        data.beginQueueRound(GameManager.get().seat(p.getUUID()).matchId());
        data.setFaction(GameManager.get().factionOf(p));
        data.setCharacterId(id);
        data.setLevel(8);
        PlayerDataProvider.set(p, data);
        p.setPos(at);
        p.setOnGround(true);
        p.setDeltaMovement(Vec3.ZERO);
        p.setYRot(yaw);
        p.setXRot(0);
        p.setMainArm(arm);
        p.damageCooldownTime = 0;
        p.hurtTime = 0;
        p.getInventory().setSelectedSlot(0);
        p.getInventory().setItem(0, ItemStack.EMPTY);
        FirstGroupGrowth.initialize(p, data);
        PlayerDataProvider.applyChosenCharacter(p, data);
    }

    private static void clear(ServerPlayer p) {
        AbilityRuntime.clear(p);
        ModShieldSystem.clearFor(p);
        KnockbackBuffer.clear(p.getUUID());
        DeathRecaps.clear(p);
        VisionSystem.clearPlayer(p);
        GameManager.get().assists().newLife(p.getUUID());
    }

    private record Seat(ServerPlayer player, PlayerData data, ItemStack weapon, int selected,
                        Vec3 feet, Vec3 velocity, float yaw, float pitch, boolean ground,
                        HumanoidArm arm, float health, int immunity, int hurt, boolean sync, double fall) {
        Seat(ServerPlayer p) {
            this(p, PlayerDataProvider.get(p), p.getInventory().getItem(0).copy(),
                    p.getInventory().getSelectedSlot(), p.position(), p.getDeltaMovement(), p.getYRot(),
                    p.getXRot(), p.onGround(), p.getMainArm(), p.getHealth(), p.damageCooldownTime, p.hurtTime,
                    p.syncVelocity, p.fallDistance);
        }
        void restore() {
            player.setPos(feet);
            player.setYRot(yaw);
            player.setXRot(pitch);
            player.setOnGround(ground);
            player.setDeltaMovement(velocity);
            player.setMainArm(arm);
            player.syncVelocity = sync;
            player.fallDistance = fall;
            // Rebuild the idle fixture's attributes without refilling the original resource data.
            var idle = new PlayerData();
            idle.copyStateFrom(data);
            PlayerDataProvider.set(player, idle);
            player.getInventory().setItem(0, ItemStack.EMPTY);
            PlayerDataProvider.applyChosenCharacter(player, idle);
            PlayerDataProvider.set(player, data);
            player.getInventory().setItem(0, weapon);
            player.getInventory().setSelectedSlot(selected);
            player.setHealth(health);
            player.damageCooldownTime = immunity;
            player.hurtTime = hurt;
        }
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
