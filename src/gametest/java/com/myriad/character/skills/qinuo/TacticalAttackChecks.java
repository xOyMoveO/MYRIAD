package com.myriad.character.skills.qinuo;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.huzuo.TwinState;
import com.myriad.character.skills.luoxia.LuoxiaBow;
import com.myriad.character.skills.yinzhe.GuState;
import com.myriad.character.skills.yunsheng.PaperCraneSkill;
import com.myriad.combat.BasicAttackAssist;
import com.myriad.combat.BasicAttackSystem;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.DamageContext;
import com.myriad.combat.DamageEventSystem;
import com.myriad.combat.ProjectileBasicAttack;
import com.myriad.combat.VanillaMeleeAttack;
import com.myriad.game.GameManager;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.match.ArenaFixtureChecks;
import com.myriad.network.NetworkSetup;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModItems;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/** Queued players and the actual combat entry points. The fixture's only brush covers (332..340,48..56). */
public final class TacticalAttackChecks {
    private static final Vec3 PATCH = new Vec3(336.5, 64, 52.5);
    private final ArenaFixtureChecks.Suite suite;
    private final ServerPlayer actor, enemy;

    private TacticalAttackChecks(ArenaFixtureChecks.Suite suite) {
        this.suite = suite;
        actor = suite.players.getFirst();
        var game = GameManager.get();
        enemy = suite.players.stream().filter(p -> game.factionOf(p) != game.factionOf(actor)).findFirst().orElseThrow();
        for (var p : suite.players) p.setPos(400.5, 64, 100.5);
        equip(enemy, "shuo");
        actor.setPos(PATCH);
        enemy.setPos(PATCH.add(0,0,-8));
        suite.check(VisionSystem.tactical(actor) && !VisionSystem.canSee(enemy,actor), "enemy starts outside brush");
    }

    public static void run(GameTestHelper h) {
        var suite = new ArenaFixtureChecks.Suite(h.getLevel().getServer());
        try {
            suite.install();
            suite.begin("3v3");
            var checks = new TacticalAttackChecks(suite);
            checks.releases();
            checks.damage();
            checks.aimAndFlight();
            checks.turretWindup();
            checks.devices();
            System.out.println("[MYRIAD-TACTICAL-ATTACK] PASS " + suite.passed.size() + " checks");
            h.succeed();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            for (var player : suite.players) AbilityRuntime.clear(player);
            GameManager.get().resetToLobby(suite.server, false);
            suite.removePlayers();
        }
    }

    private static void equip(ServerPlayer p, String id) {
        AbilityRuntime.clear(p);
        VisionSystem.clearPlayer(p);
        var data = PlayerDataProvider.get(p);
        data.setCharacterId(id);
        CharacterType.applyInitialAttributes(p, CharacterType.byId(id));
        p.setHealth(p.getMaxHealth());
        p.damageCooldownTime = 0;
        p.setYRot(0);
        p.setXRot(0);
        data.setMana(1000);
        data.setSkillLevel(FirstGroupSkills.node(id,2).getId(),1);
        var weapon = new ItemStack(ModItems.initialWeaponItem(id));
        weapon.set(DataComponents.UNBREAKABLE, Unit.INSTANCE);
        p.setItemSlot(EquipmentSlot.MAINHAND, weapon);
    }

    private long now() { return actor.level().getGameTime(); }

    private void releases() {
        equip(actor, "lingyuan");
        actor.resetAttackStrengthTicker();
        suite.receive(actor, new NetworkSetup.BasicAttackPayload(-1));
        suite.check(!VisionSystem.revealed(actor), "a rejected recovering click is not a swing");
        VanillaMeleeAttack.resetAttackRecovery(actor);
        suite.receive(actor, new NetworkSetup.BasicAttackPayload(-1));
        suite.check(VisionSystem.canSee(enemy,actor) && actor.getAttackStrengthScale(.5f) >= 1,
                "an accepted air swing reveals without changing recovery");
        suite.clock(now()+60);
        suite.check(!VisionSystem.canSee(enemy,actor), "air swing expires after sixty ticks");
        equip(actor, "luoxia");
        LuoxiaBow.input(actor, LuoxiaBow.PRESS);
        suite.check(LuoxiaBow.drawing(actor) && !VisionSystem.revealed(actor), "bow draw starts without release");
        LuoxiaBow.input(actor, LuoxiaBow.CANCEL);
        suite.check(!VisionSystem.revealed(actor), "cancelling draw does not reveal");
        equip(actor, "qingluo");
        var heal = AbilityRuntime.request(actor, PlayerDataProvider.get(actor), FirstGroupSkills.node("qingluo",2),0);
        suite.check(heal != null && heal.committed() && !VisionSystem.revealed(actor), "self healing preserves cover");
        equip(actor, "yingxiao");
        var dagger = FirstGroupSkills.node("yingxiao",2);
        var cancelled = AbilityRuntime.request(actor, PlayerDataProvider.get(actor), dagger, 4);
        suite.check(cancelled != null && !cancelled.committed() && !VisionSystem.revealed(actor), "windup is not release");
        AbilityRuntime.cancel(actor);
        suite.clock(now()+5);
        AbilityRuntime.tick(actor);
        suite.check(!VisionSystem.revealed(actor), "cancelled windup stays concealed");
        var launched = AbilityRuntime.request(actor, PlayerDataProvider.get(actor), dagger, 0);
        suite.check(launched != null && launched.committed() && VisionSystem.revealed(actor),
                "a dagger aimed away from all enemies reveals at launch");
    }

    private void damage() {
        equip(actor, "yinzhe");
        VisionSystem.clearPlayer(enemy);
        var zero = new DamageContext(enemy, actor.damageSources().playerAttack(actor), 1);
        DamageEventSystem.onIncomingDamage(zero);
        DamageEventSystem.onDamageApplied(zero, 0);
        suite.check(!VisionSystem.revealed(actor) && !VisionSystem.revealed(enemy),
                "no settled health or shield loss grants no exposure");
        ModShieldSystem.grant(enemy, "tactical", 200, 120);
        float hp = enemy.getHealth();
        DamageCalc.dealUncriticalSkillDamage(actor,enemy,5,DamageCalc.Kind.TRUE,2);
        suite.check(VisionSystem.revealed(enemy) && enemy.getHealth() == hp && !VisionSystem.revealed(actor),
                "absorbed impact exposes only the recipient");
        ModShieldSystem.clearFor(enemy);
        enemy.damageCooldownTime = 0;
        VisionSystem.clearPlayer(enemy);
        GuState.basic(actor,enemy);
        suite.clock(now()+20);
        GuState.tick(actor);
        suite.check(enemy.getHealth()<hp && VisionSystem.revealed(enemy) && !VisionSystem.revealed(actor),
                "a poison pulse refreshes victim exposure without disclosing the applier");
    }

    private void aimAndFlight() {
        equip(actor,"yunsheng");
        equip(enemy,"shuo");
        actor.setPos(PATCH.add(0,0,-8));
        enemy.setPos(PATCH);
        var skill = FirstGroupSkills.node("yunsheng",2);
        var cast = AbilityRuntime.context(actor,skill);
        var eye = actor.getEyePosition();
        var segment = ProjectileBasicAttack.clip(actor,eye,eye.add(0,0,10));
        suite.check(cast.target(12,false)==null && !BasicAttackAssist.canAssist(actor,enemy)
                && segment.candidates(.1,t -> t == enemy).contains(enemy)
                && segment.contact(enemy.getBoundingBox(),.1,10).isPresent(),
                "a hidden body has real collision but cannot attract assistance or a fresh lock");
        enemy.setPos(PATCH.add(0,0,-5));
        suite.check(cast.target(12,false)==enemy, "outside target acquired");
        float hp = enemy.getHealth();
        skill.release(cast);
        enemy.setPos(PATCH);
        suite.check(!VisionSystem.canLock(actor,enemy), "the launched target enters cover");
        for (int i=0; i<PaperCraneSkill.flightTicks()+2; i++) {
            suite.clock(now()+1);
            AbilityRuntime.tick(actor);
        }
        suite.check(enemy.getHealth()<hp && VisionSystem.revealed(enemy),
                "existing paper crane follows a legal target into brush");
    }

    private void turretWindup() {
        equip(actor,"qinuo");
        equip(enemy,"shuo");
        actor.setPos(PATCH.add(0,0,-10));
        enemy.setPos(PATCH.add(0,0,-5));
        var state = QinuoState.of(actor);
        var rail = state.guns[1];
        rail.pos = actor.getEyePosition().add(2,0,0);
        rail.set(state, Drone.Phase.PLACED);
        rail.landed = now();
        suite.clock(now()+6+Math.floorMod(1-now(),3));
        state.mark = enemy;
        state.markUntil = now()+60;
        rail.tick(state,1);
        suite.check(rail.warning > 0 && rail.aim.equals(enemy.getBoundingBox().getCenter()),
                "heavy cannon selected the exposed hero");
        enemy.setPos(PATCH);
        suite.check(!rail.canAim(state,enemy), "a prior mark is not current sight");
        for (int i=0; i<7; i++) {
            suite.clock(now()+1);
            rail.tick(state,1);
        }
        suite.check(rail.warning<=0 && state.shots.isEmpty() && !VisionSystem.revealed(actor),
                "losing sight during the cannon windup prevents launch");
    }

    private void devices() {
        equip(actor,"qinuo");
        equip(enemy,"shuo");
        actor.setPos(PATCH);
        enemy.setPos(PATCH.add(0,0,-8));
        var state = QinuoState.of(actor);
        var gun = state.guns[0];
        gun.pos = PATCH.add(2,1,0);
        gun.set(state, Drone.Phase.PLACED);
        OrbitView.devices(state);
        suite.check(OrbitDevices.visibleEmplacements(enemy,actor).isEmpty(), "unseen emplacement stays hidden");
        gun.shoot(state,enemy.getEyePosition(),gun.damage(),true,true);
        OrbitView.devices(state);
        suite.check(!VisionSystem.canSee(enemy,actor) && OrbitDevices.visibleEmplacements(enemy,actor).contains(gun.pos),
                "gun fire exposes the placed gun, not its hidden owner");
        suite.clock(now()+60);
        suite.check(OrbitDevices.visibleEmplacements(enemy,actor).isEmpty(), "independent gun exposure expires");
        QinuoState.clear(actor);
        equip(actor,"huzuo");
        TwinState.tick(actor);
        var partner = TwinState.actors(actor).getFirst();
        partner.setPos(PATCH.add(1,0,0));
        suite.check(!VisionSystem.canSee(enemy,partner), "the reserve body starts concealed");
        DamageCalc.dealUncriticalSkillDamage(enemy,partner,5,DamageCalc.Kind.TRUE,2);
        suite.check(VisionSystem.canSee(enemy,partner) && !VisionSystem.revealed(actor),
                "an independent reserve-pool hit reveals only that actor");
    }
}
