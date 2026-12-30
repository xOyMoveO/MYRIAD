package com.myriad.client;

import com.myriad.character.CharacterType;
import com.myriad.client.hud.CombatHudLayout;
import com.myriad.client.hud.CombatHudLayout.Bounds;
import com.myriad.client.hud.HudGeometry;
import com.myriad.client.gui.choice.NexusLayout;
import com.myriad.client.hud.HudLayoutConfig;
import com.myriad.client.hud.HudLayoutConfig.Element;
import com.myriad.client.state.ClientPreferences;
import com.myriad.client.state.TacticalBeltPolicy;
import com.myriad.game.ModState;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.payload.UseSupplyPayload;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import com.myriad.registry.ModItems;
import java.nio.file.Files;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;

/** Verifies tactical belt policy, smart E-key hub routing, HUD geometry, and server-side belt supply use. */
public final class TacticalBeltAndHubChecks {
    private TacticalBeltAndHubChecks() {}

    public static void run(GameTestHelper h) {
        var pair = new com.myriad.client.state.HubShortcut();
        h.assertTrue(!pair.press(1), "unarmed");
        pair.arm(20);
        h.assertTrue(!pair.press(30), "hold is not a pair");
        pair.arm(100);
        pair.release();
        h.assertTrue(!pair.expired(450) && pair.press(450) && !pair.press(451), "one action per pair");
        pair.arm(600);
        pair.release();
        h.assertTrue(pair.expired(951) && !pair.press(951) && !pair.armed(), "late press");
        for (int tab = -1; tab <= 3; tab++) {
            h.assertTrue(com.myriad.client.state.HubShortcut.restore(tab, 3, 1)
                    == (tab >= 0 && tab < 3 ? tab : 1), "remember or fallback " + tab);
        }
        verifyPolicyMatrix(h);
        verifyHudBeltGeometryAndPrefs(h);
        verifyServerBeltTrigger(h);
        h.succeed();
    }

    private static void verifyPolicyMatrix(GameTestHelper h) {
        // 1. Hotbar replacement & lock: active in MYRIAD survival/adventure, off in creative/spectator/vanilla
        h.assertTrue(TacticalBeltPolicy.replacesVanillaHotbar(true, false, true, false),
                "MYRIAD combat/training replaces vanilla 9-slot hotbar");
        h.assertTrue(TacticalBeltPolicy.replacesVanillaHotbar(false, true, false, false),
                "MYRIAD lobby hides vanilla hotbar");
        h.assertTrue(!TacticalBeltPolicy.replacesVanillaHotbar(true, false, true, true),
                "Creative/spectator retains vanilla hotbar");
        h.assertTrue(!TacticalBeltPolicy.replacesVanillaHotbar(false, false, false, false),
                "Vanilla mode outside lobby keeps vanilla hotbar");

        h.assertTrue(TacticalBeltPolicy.locksHotbar(true, true, true, false),
                "Combat/training with selected hero locks slot 0 weapon");
        h.assertTrue(!TacticalBeltPolicy.locksHotbar(true, true, true, true),
                "Creative/spectator never locks hotbar switching");
        h.assertTrue(!TacticalBeltPolicy.locksHotbar(true, true, false, false),
                "No hero selected does not lock hotbar");

        h.assertTrue(TacticalBeltPolicy.showsBelt(true, false, true, false),
                "Combat/training displays the 3-slot tactical belt");
        h.assertTrue(!TacticalBeltPolicy.showsBelt(true, true, true, false),
                "Lobby hides combat tactical belt");
        h.assertTrue(!TacticalBeltPolicy.showsBelt(true, false, true, true),
                "Creative/spectator hides tactical belt");

        // 2. E-key interception matrix
        h.assertTrue(TacticalBeltPolicy.interceptsInventoryKey(true, false, false, false),
                "E opens Smart Hub during MYRIAD play");
        h.assertTrue(TacticalBeltPolicy.interceptsInventoryKey(false, true, false, false),
                "E opens Lobby menu inside myriad:lobby");
        h.assertTrue(!TacticalBeltPolicy.interceptsInventoryKey(true, false, true, false),
                "Creative/spectator keeps vanilla E inventory");
        h.assertTrue(!TacticalBeltPolicy.interceptsInventoryKey(true, false, false, true),
                "Already-open screen does not re-trigger E interception");
        h.assertTrue(!TacticalBeltPolicy.interceptsInventoryKey(false, false, false, false),
                "Mod disabled outside lobby keeps vanilla E inventory");
        h.assertTrue(TacticalBeltPolicy.resolveEKeyDestination(true, false, true, false, false)
                        == TacticalBeltPolicy.EKeyDestination.TRAINING,
                "E opens training panel by default inside the training ground");
        h.assertTrue(TacticalBeltPolicy.resolveEKeyDestination(true, true, false, false, false)
                        == TacticalBeltPolicy.EKeyDestination.LOBBY,
                "E opens lobby screen inside the lobby");
        h.assertTrue(TacticalBeltPolicy.resolveEKeyDestination(true, false, false, false, false)
                        == TacticalBeltPolicy.EKeyDestination.SMART_HUB,
                "E opens Smart Hub during combat outside lobby and training ground");

        // 2b. Consumable radial wheel sector geometry
        h.assertTrue(TacticalBeltPolicy.wheelSector(0, 0, 28, 5) == -1,
                "Center deadzone cancels radial consumable wheel");
        h.assertTrue(TacticalBeltPolicy.wheelSector(0, -60, 28, 5) == 0,
                "Upward aim selects sector 0 (blood_pill)");
        h.assertTrue(TacticalBeltPolicy.wheelSector(60, -10, 28, 5) == 1,
                "Upper-right aim selects sector 1 (mana_pill)");
        h.assertTrue(TacticalBeltPolicy.wheelSector(-60, -10, 28, 5) == 4,
                "Upper-left aim selects sector 4 (spirit_snare)");

        // 2d. First-person arm visibility stays visible in lobby
        h.assertTrue(!TacticalBeltPolicy.shouldHideFirstPersonArms(true, true, true, false, false),
                "Player hand is NOT hidden in the lobby");
        h.assertTrue(TacticalBeltPolicy.shouldHideFirstPersonArms(true, false, true, false, false),
                "Player hand remains hidden in MYRIAD first-person combat");

        // 3. Smart Hub tab routing priority
        h.assertTrue(TacticalBeltPolicy.smartHubTab(1, true, true, true, 500, false, false, false)
                        == TacticalBeltPolicy.TAB_SKILLS,
                "Unspent skill point with learnable skill focuses Skills tab");
        h.assertTrue(TacticalBeltPolicy.smartHubTab(1, false, true, true, 500, false, true, true)
                        == TacticalBeltPolicy.TAB_ATTRIBUTES,
                "Unspendable skill point (level-gated) falls through to Attributes");
        h.assertTrue(TacticalBeltPolicy.smartHubTab(0, false, true, true, 120, false, false, true)
                        == TacticalBeltPolicy.TAB_SUPPLIES,
                "In fountain with supply gold (<360G) and missing potion focuses Supplies tab");
        h.assertTrue(TacticalBeltPolicy.smartHubTab(0, false, true, true, 400, false, false, false)
                        == TacticalBeltPolicy.TAB_ATTRIBUTES,
                "In fountain with >=360G for attributes focuses Attributes tab");
        h.assertTrue(TacticalBeltPolicy.smartHubTab(0, false, true, true, 0, true, false, true)
                        == TacticalBeltPolicy.TAB_SUPPLIES,
                "Free training with missing supplies focuses Supplies tab");
        h.assertTrue(TacticalBeltPolicy.smartHubTab(0, false, false, true, 120, false, false, false)
                        == TacticalBeltPolicy.TAB_ATTRIBUTES,
                "Outside fountain (cannot buy supplies) focuses Attributes tab");
    }

    private static void verifyHudBeltGeometryAndPrefs(GameTestHelper h) {
        for (int[] size : new int[][]{{320,180},{320,240},{427,240},{640,360},{960,540},{1920,1080},{3840,1080}}) {
            var quick = NexusLayout.create(size[0], size[1], true, false);
            var full = NexusLayout.create(size[0], size[1], false, false);
            for (var l : java.util.List.of(quick, full))
                h.assertTrue(l.x() >= 0 && l.y() >= 0 && l.x() + l.w() * l.scale() <= size[0]
                        && l.y() + l.h() * l.scale() <= size[1], "Nexus remains inside scaled GUI");
            h.assertTrue(full.list().right() < full.details().x() && full.list().w() > 180
                    && (full.hero().w() == 0 || full.hero().right() < full.list().x()), "Readable list and distinct details");
            for (int row=0; row<3; row++) for (int col=0; col<2*(row+1); col++) {
                var b = quick.quickItem(row, col);
                double x = quick.x() + (b.x() + b.w()/2f) * quick.scale();
                double y = quick.y() + (b.y() + b.h()/2f) * quick.scale();
                h.assertTrue(b.contains(quick.localX(x),quick.localY(y)) && b.right() < quick.w()
                        && b.bottom() < 232 && (col == 0 || !b.overlaps(quick.quickItem(row,col-1))),
                        "All twelve quick actions are distinct and hit-tested in draw coordinates");
            }
        }
        var beltDefaults = HudLayoutConfig.defaults(Element.BELT);
        var combatDefaults = HudLayoutConfig.defaults(Element.COMBAT);
        h.assertTrue(TacticalBeltAndHubChecks.class.getResource("/assets/myriad/textures/gui/twin_swap.png") != null,
                "Dedicated twin swap atlas is packaged");
        h.assertTrue(beltDefaults.x() == 0F && beltDefaults.y() == 1F,
                "Tactical belt defaults to lower-left corner");
        h.assertTrue(combatDefaults.x() == .50F && combatDefaults.y() == 1F,
                "Combat skill panel defaults to bottom-center");
        for (var size : new int[][]{{320, 180}, {384, 216}, {427, 240}, {480, 270}, {640, 360}, {960, 540}}) {
            var box = HudGeometry.at(Element.BELT, beltDefaults, size[0], size[1]);
            h.assertTrue(box.x() == CombatHudLayout.GAP
                            && box.y() + box.h() == size[1] - CombatHudLayout.GAP
                            && box.x() + box.w() <= size[0] && box.y() >= 0,
                    "Tactical belt stays anchored at lower-left inside viewport at " + size[0] + "x" + size[1]);
            h.assertTrue(box.w() <= TacticalBeltPolicy.BELT_WIDTH && box.h() <= TacticalBeltPolicy.BELT_HEIGHT,
                    "Tactical belt preserves compact dimensions");

            Bounds beltBounds = new Bounds(box.x(), box.y(), box.w(), box.h());
            var combat = CombatHudLayout.atCentered(size[0], size[1], combatDefaults.x(), combatDefaults.y(),
                    combatDefaults.scale(), 0, 0, false, beltBounds);
            h.assertTrue(combat != null, "Centered combat layout fits at " + size[0] + "x" + size[1]);
            Bounds cb = combat.bounds();
            h.assertTrue(cb.x() >= CombatHudLayout.GAP && cb.right() <= size[0] - CombatHudLayout.GAP
                            && cb.y() >= CombatHudLayout.GAP && cb.bottom() <= size[1] - CombatHudLayout.GAP,
                    "Combat panel stays inside viewport at " + size[0] + "x" + size[1]);
            boolean disjoint = cb.x() >= beltBounds.right() + CombatHudLayout.GAP
                    || cb.right() <= beltBounds.x() - CombatHudLayout.GAP
                    || cb.bottom() <= beltBounds.y() - CombatHudLayout.GAP
                    || cb.y() >= beltBounds.bottom() + CombatHudLayout.GAP;
            h.assertTrue(disjoint, "Combat panel and lower-left tactical belt never overlap at " + size[0] + "x" + size[1]);
            for (float anchor : new float[]{0, .5f, 1}) {
                for (float scale : new float[]{.75f, 1, 1.5f}) {
                    var panel = CombatHudLayout.atCentered(size[0],size[1],anchor,1,scale,3,0,false,beltBounds);
                    Bounds swap = CombatHudLayout.twinSwap(panel,size[0],size[1],beltBounds);
                    h.assertTrue(swap != null && swap.x() >= 0 && swap.y() >= 0
                                    && swap.right() <= size[0] && swap.bottom() <= size[1],
                            "Twin swap stays in view at "+size[0]+"x"+size[1]+" scale "+scale);
                    for (Bounds obstacle : new Bounds[]{panel.bounds(),beltBounds}) {
                        h.assertTrue(swap.right() <= obstacle.x() || swap.x() >= obstacle.right()
                                        || swap.bottom() <= obstacle.y() || swap.y() >= obstacle.bottom(),
                                "Twin swap clears skill panel and belt");
                    }
                    if (anchor == .5f && scale == 1 && size[0] >= 427) {
                        h.assertTrue(swap.right() < cb.x() && cb.x()-swap.right() <= 4 && swap.bottom() == cb.bottom(),
                                "Twin swap sits immediately left of the portrait");
                    }
                }
            }
            if (size[0] >= 427) {
                h.assertTrue(Math.abs((cb.x() + cb.right()) - size[0]) <= 1
                                && cb.bottom() == size[1] - CombatHudLayout.GAP,
                        "Combat panel stays centered on bottom edge at " + size[0] + "x" + size[1]);
                h.assertTrue(!combat.compact(),
                        "Combat panel keeps circular hero portrait visible at " + size[0] + "x" + size[1]);
            }
            if (size[0] >= 640) {
                h.assertTrue(!combat.attackRow(),
                        "Combat panel uses wide dual side-slot MOBA layout at " + size[0] + "x" + size[1]);
            }
            var minimap = HudGeometry.at(Element.MINIMAP, HudLayoutConfig.defaults(Element.MINIMAP), size[0], size[1]);
            if (size[0] <= 480 && size[1] <= 270) {
                h.assertTrue(minimap.h() <= size[1] * 0.45F && cb.height() <= size[1] * 0.22F,
                        "Large GUI scale auto-shrinks default minimap and combat HUD to keep view clear at "
                                + size[0] + "x" + size[1] + " (minimap=" + minimap.h() + ", combat=" + cb.height() + ")");
                h.assertTrue(box.w() < TacticalBeltPolicy.BELT_WIDTH && combat.scale() < 0.75F,
                        "Large GUI scale trims belt and combat HUD scales cleanly at " + size[0] + "x" + size[1]);
            }
            if (size[0] >= 800 && size[1] >= 450) {
                h.assertTrue(HudGeometry.viewportScale(size[0], size[1]) == 1.0F && combat.scale() == 1.0F
                                && minimap.w() == com.myriad.client.render.MinimapOverlay.SIZE,
                        "Roomy GUI scale preserves full 1.0 default HUD sizing at " + size[0] + "x" + size[1]);
            }
            // Creative/spectator vanilla hotbar clearance
            Bounds vanilla = CombatHudLayout.hotbar(size[0], size[1], 0, 0);
            var aboveVanilla = CombatHudLayout.atCentered(size[0], size[1], combatDefaults.x(), combatDefaults.y(),
                    combatDefaults.scale(), 0, 0, false, vanilla);
            h.assertTrue(aboveVanilla != null && aboveVanilla.bounds().bottom() <= vanilla.y() - CombatHudLayout.GAP,
                    "Bottom-center combat panel clears vanilla hotbar at " + size[0] + "x" + size[1]);
        }
        try {
            var dir = Files.createTempDirectory("myriad-belt-prefs");
            var prefs = new ClientPreferences(dir, 640, 360);
            h.assertTrue(prefs.state(Element.BELT).equals(beltDefaults),
                    "ClientPreferences initializes BELT element to default lower-left state");
            var moved = new HudLayoutConfig.State(0.75f, 0.85f, 1.15f, false);
            prefs.put(Element.BELT, moved);
            var key = ClientPreferences.Option.HUB_DOUBLE_APPLY;
            h.assertTrue(prefs.value(key) == 0, "purchases require opt-in");
            prefs.change(key, 1);
            prefs.save();
            var reloaded = new ClientPreferences(dir, 640, 360);
            h.assertTrue(reloaded.value(key) == 1, "double tap saved");
            h.assertTrue(reloaded.state(Element.BELT).equals(moved),
                    "ClientPreferences persists custom BELT position, scale, and visibility");
            reloaded.resetHud();
            h.assertTrue(reloaded.state(Element.BELT).equals(HudLayoutConfig.defaults(Element.BELT)),
                    "resetHud restores BELT element cleanly");

            // Legacy v1 preferences (pre-swap defaults) migrate automatically to bottom-center COMBAT + lower-left BELT
            var legacyDir = Files.createTempDirectory("myriad-belt-legacy");
            Files.writeString(legacyDir.resolve("myriad-client.json"), """
                    {
                      "hud": {
                        "combat": {"x": 0.0, "y": 1.0, "scale": 1.1, "visible": true},
                        "belt": {"x": 0.5, "y": 1.0, "scale": 0.9, "visible": true}
                      },
                      "options": {}
                    }
                    """);
            var migrated = new ClientPreferences(legacyDir, 640, 360);
            h.assertTrue(migrated.state(Element.COMBAT).equals(new HudLayoutConfig.State(.5f, 1f, 1.1f, true)),
                    "Legacy v1 default COMBAT migrates to bottom-center while keeping user scale");
            h.assertTrue(migrated.state(Element.BELT).equals(new HudLayoutConfig.State(0f, 1f, 0.9f, true)),
                    "Legacy v1 default BELT migrates to lower-left while keeping user scale");
        } catch (Exception e) {
            throw new AssertionError("Failed to verify ClientPreferences BELT persistence", e);
        }
    }

    private static void verifyServerBeltTrigger(GameTestHelper h) {
        boolean oldMod = ModState.isEnabled();
        boolean oldTraining = TrainingMode.isEnabled();
        try {
            ModState.setEnabled(true);
            TrainingMode.setEnabled(true);
            ServerPlayer player = h.makeMockServerPlayerInLevel();
            player.setGameMode(GameType.SURVIVAL);
            PlayerData data = PlayerDataProvider.get(player);
            data.setCharacterId(CharacterType.HANZE.getId());
            var maxManaAttr = player.getAttribute(ModAttributes.MAX_MANA);
            if (maxManaAttr != null) maxManaAttr.setBaseValue(400.0);
            TacticalSupplySystem.clearPlayer(player);

            // Weapon stays in slot 0; supplies sit in main backpack slots (9+), never held in mainhand!
            player.getInventory().setItem(0, new ItemStack(ModItems.SHUANGBING.get()));
            player.getInventory().setSelectedSlot(0);
            player.getInventory().setItem(9, new ItemStack(ModItems.BLOOD_PILL.get(), 2));
            player.getInventory().setItem(10, new ItemStack(ModItems.MANA_PILL.get(), 2));
            player.getInventory().setItem(11, new ItemStack(ModItems.TRUE_SIGHT_CHARM.get(), 1));

            // 1. Injured player triggers SLOT_POTION -> consumes blood_pill while keeping slot 0 weapon selected
            player.setHealth(Math.max(1f, player.getMaxHealth() * 0.5f));
            data.setMana(10f);
            boolean usedBlood = TacticalSupplySystem.tryUseBeltSlot(player, UseSupplyPayload.SLOT_POTION);
            h.assertTrue(usedBlood, "Belt SLOT_POTION succeeds for injured player");
            h.assertTrue(player.getInventory().getSelectedSlot() == 0,
                    "Mainhand weapon slot stays locked at 0 after belt potion use");
            h.assertTrue(player.getInventory().getItem(9).getCount() == 1,
                    "Injured player consumed 1 blood_pill from backpack slot 9");
            h.assertTrue(player.getInventory().getItem(10).getCount() == 2,
                    "mana_pill untouched when blood_pill was prioritized");

            // 2. Pressing SLOT_POTION again while blood_pill regen is already active smartly consumes mana_pill!
            boolean usedMana = TacticalSupplySystem.tryUseBeltSlot(player, UseSupplyPayload.SLOT_POTION);
            h.assertTrue(usedMana, "Second SLOT_POTION press smartly uses mana_pill while blood_pill is active");
            h.assertTrue(player.getInventory().getItem(10).getCount() == 1,
                    "Consumed 1 mana_pill from backpack slot 10");

            // 3. SLOT_VISION activates true_sight_charm from backpack slot 11 without swapping slot 0
            boolean usedVision = TacticalSupplySystem.tryUseBeltSlot(player, UseSupplyPayload.SLOT_VISION);
            h.assertTrue(usedVision && TacticalSupplySystem.hasActiveTrueSight(player),
                    "Belt SLOT_VISION activates true_sight_charm from backpack");
            h.assertTrue(player.getInventory().getItem(11).isEmpty(),
                    "true_sight_charm consumed from backpack slot 11");
            h.assertTrue(player.getInventory().getSelectedSlot() == 0,
                    "Mainhand weapon slot remains 0 after vision trinket activation");

            // 4. Empty SLOT_TRAP returns false cleanly
            h.assertTrue(!TacticalSupplySystem.tryUseBeltSlot(player, UseSupplyPayload.SLOT_TRAP),
                    "Empty belt slot returns false without error");

            // 5. Explicit wheel item trigger uses the exact requested pill
            TacticalSupplySystem.clearRegeneration(player);
            player.setHealth(Math.max(1f, player.getMaxHealth() * 0.5f));
            data.setMana(10f);
            boolean explicitMana = TacticalSupplySystem.tryUseBeltSlot(player, UseSupplyPayload.ITEM_MANA_PILL);
            h.assertTrue(explicitMana && player.getInventory().getItem(10).isEmpty()
                            && player.getInventory().getItem(9).getCount() == 1,
                    "Wheel ITEM_MANA_PILL consumes mana_pill explicitly even while HP is low");

            TacticalSupplySystem.clearPlayer(player);
        } finally {
            TrainingMode.setEnabled(oldTraining);
            ModState.setEnabled(oldMod);
        }
    }
}
