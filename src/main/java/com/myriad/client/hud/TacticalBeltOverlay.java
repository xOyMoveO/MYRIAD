package com.myriad.client.hud;

import com.myriad.MyriadClient;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.gui.CultivationIcons;
import com.myriad.client.gui.choice.SkillChoiceLayout.Box;
import com.myriad.client.gui.choice.SkillChoiceTheme;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.state.TacticalBeltClient;
import com.myriad.client.state.TacticalBeltPolicy;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.registry.ModAttributes;
import com.myriad.registry.ModItems;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;

/**
 * Compact 3-slot lower-left tactical belt (Potion / Vision Trinket / Spirit Snare)
 * replacing the vanilla 9-slot hotbar during MYRIAD matches and training.
 */
public final class TacticalBeltOverlay {
    public static final int WIDTH = TacticalBeltPolicy.BELT_WIDTH;
    public static final int HEIGHT = TacticalBeltPolicy.BELT_HEIGHT;
    private static final int SLOT_SIZE = 28;
    private static final int SLOT_STEP = 30;
    private static final int FIRST_X = 6;
    private static final int SLOT_Y = 3;

    private TacticalBeltOverlay() {}

    public static void render(GuiGraphicsExtractor gui, Font font) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.gui.hud.isHidden()) return;
        com.myriad.client.render.TacticalPlacementPreview.renderHudHint(gui, font);
        if (!TacticalBeltClient.showsBelt()) return;
        LocalPlayer player = mc.player;
        if (player == null || !player.isAlive() || ClientDataHolder.syncedCounter("hero_respawn") > 0) return;

        int bloodCount = TacticalBeltClient.countItem(player, ModItems.BLOOD_PILL.get());
        int manaCount = TacticalBeltClient.countItem(player, ModItems.MANA_PILL.get());
        int totemCount = TacticalBeltClient.countItem(player, ModItems.SCOUT_TOTEM.get());
        int charmCount = TacticalBeltClient.countItem(player, ModItems.TRUE_SIGHT_CHARM.get());
        int snareCount = TacticalBeltClient.countItem(player, ModItems.SPIRIT_SNARE.get());

        int bloodTicks = ClientDataHolder.buffTicks("blood_pill");
        int manaTicks = ClientDataHolder.buffTicks("mana_pill");

        String potionId = chooseDisplayPotion(player, bloodCount, manaCount, bloodTicks, manaTicks);
        int potionCount = bloodCount + manaCount;
        float potionProgress = 0f;
        int potionBarColor = SkillChoiceTheme.HP_HI;
        if (bloodTicks > 0 && ("blood_pill".equals(potionId) || manaTicks <= 0)) {
            potionProgress = Math.clamp(bloodTicks / (float) TacticalSupplySystem.BLOOD_DURATION, 0f, 1f);
            potionBarColor = SkillChoiceTheme.HP_HI;
        } else if (manaTicks > 0) {
            potionProgress = Math.clamp(manaTicks / (float) TacticalSupplySystem.MANA_DURATION, 0f, 1f);
            potionBarColor = SkillChoiceTheme.MANA_HI;
        }

        String visionId = charmCount > 0 && totemCount == 0 ? "true_sight_charm" : "scout_totem";
        int visionCount = totemCount + charmCount;

        int baseX = CombatHudLayout.GAP;
        int baseY = gui.guiHeight() - HEIGHT - CombatHudLayout.GAP;
        drawBelt(gui, font, baseX, baseY,
                potionId, potionCount, bloodCount > 0 && manaCount > 0, potionProgress, potionBarColor,
                visionId, visionCount,
                "spirit_snare", snareCount);
    }

    public static void drawEditor(GuiGraphicsExtractor gui, Font font) {
        int baseX = CombatHudLayout.GAP;
        int baseY = gui.guiHeight() - HEIGHT - CombatHudLayout.GAP;
        drawBelt(gui, font, baseX, baseY,
                "blood_pill", 2, true, 0.55f, SkillChoiceTheme.HP_HI,
                "scout_totem", 1,
                "spirit_snare", 1);
    }

    private static void drawBelt(
            GuiGraphicsExtractor gui, Font font, int x, int y,
            String potionId, int potionCount, boolean dualPotions, float potionProgress, int potionBarColor,
            String visionId, int visionCount,
            String trapId, int trapCount) {
        if (com.myriad.client.gui.astral.Astral.enabled()) {
            CombatHudOverlay.plate(gui, x, y, WIDTH, HEIGHT);
        } else {
            // Outer shadow & Xuan-stone bronze frame matching CombatHud & SkillChoiceTheme
            gui.fill(x - 1, y - 1, x + WIDTH + 1, y + HEIGHT + 1, 0x8003080C);
            gui.fill(x, y, x + WIDTH, y + HEIGHT, 0xFF5D7670);
            gui.fill(x + 1, y + 1, x + WIDTH - 1, y + HEIGHT - 1, 0xE60B1A21);
            gui.fill(x + 2, y + 1, x + WIDTH - 2, y + 2, 0x70C6A268);
            gui.fill(x + 2, y + HEIGHT - 2, x + WIDTH - 2, y + HEIGHT - 1, 0x88060D12);
            // Corner jewel glints
            gui.fill(x + 2, y + 2, x + 3, y + 3, 0xCCDEFFF4);
            gui.fill(x + WIDTH - 3, y + 2, x + WIDTH - 2, y + 3, 0xCCDEFFF4);
            gui.fill(x + 2, y + HEIGHT - 3, x + 3, y + HEIGHT - 2, 0x88C6A268);
            gui.fill(x + WIDTH - 3, y + HEIGHT - 3, x + WIDTH - 2, y + HEIGHT - 2, 0x88C6A268);
        }

        drawSlot(gui, font, x + FIRST_X, y + SLOT_Y,
                potionId, potionCount, dualPotions, potionProgress, potionBarColor,
                keyCap(MyriadClient.KEY_SUPPLY_POTION), 0);
        drawSlot(gui, font, x + FIRST_X + SLOT_STEP, y + SLOT_Y,
                visionId, visionCount, false, 0f, SkillChoiceTheme.JADE,
                keyCap(MyriadClient.KEY_SUPPLY_VISION), 1);
        drawSlot(gui, font, x + FIRST_X + SLOT_STEP * 2, y + SLOT_Y,
                trapId, trapCount, false, 0f, SkillChoiceTheme.GOLD_BRIGHT,
                keyCap(MyriadClient.KEY_SUPPLY_TRAP), 2);
    }

    private static void drawSlot(
            GuiGraphicsExtractor gui, Font font, int sx, int sy,
            String supplyId, int count, boolean dualHint, float activeProgress, int barColor,
            String keyLabel, int index) {
        boolean owned = count > 0;
        Box frame = new Box(sx, sy, SLOT_SIZE, SLOT_SIZE);
        SkillChoiceTheme.iconFrame(gui, frame, owned, !owned);
        if (owned) {
            if (activeProgress > 0f) {
                float pulse = MenuMotion.breath(index * 1.1);
                int glowA = Math.round(0x22 + pulse * 0x24);
                gui.fill(sx + 1, sy + 1, sx + SLOT_SIZE - 1, sy + SLOT_SIZE - 1, (glowA << 24) | (barColor & 0x00FFFFFF));
            }
            CultivationIcons.supply(gui, supplyId, new Box(sx + 4, sy + 3, 20, 20));
            if (dualHint) {
                // Small top-left jade/blue pip indicating both blood & mana pills are stocked
                gui.fill(sx + 3, sy + 3, sx + 6, sy + 6, 0xFF071117);
                gui.fill(sx + 4, sy + 4, sx + 5, sy + 5, SkillChoiceTheme.MANA_HI);
            }
            String badge = count > 1 ? String.valueOf(count) : "1";
            int bw = font.width(badge);
            gui.fill(sx + SLOT_SIZE - bw - 3, sy + SLOT_SIZE - 10, sx + SLOT_SIZE - 1, sy + SLOT_SIZE - 1, 0xB8071016);
            gui.text(font, badge, sx + SLOT_SIZE - bw - 2, sy + SLOT_SIZE - 9, SkillChoiceTheme.GOLD_BRIGHT);
        } else {
            // Subtle dimmed empty slot hint
            CultivationIcons.supply(gui, supplyId, new Box(sx + 5, sy + 4, 18, 18));
            gui.fill(sx + 2, sy + 2, sx + SLOT_SIZE - 2, sy + SLOT_SIZE - 2, 0x9C0A161D);
        }

        // Active duration bar along top edge of slot
        if (activeProgress > 0f) {
            int barW = Math.max(2, Math.round((SLOT_SIZE - 4) * activeProgress));
            gui.fill(sx + 2, sy + 1, sx + SLOT_SIZE - 2, sy + 3, 0xCC060D12);
            gui.fill(sx + 2, sy + 1, sx + 2 + barW, sy + 3, barColor);
        }

        // Compact keycap pill overlapping bottom edge
        if (!keyLabel.isEmpty()) {
            int kw = Math.min(SLOT_SIZE, Math.max(12, font.width(keyLabel) + 6));
            int kx = sx + (SLOT_SIZE - kw) / 2;
            int ky = sy + SLOT_SIZE - 3;
            gui.fill(kx, ky, kx + kw, ky + 9, owned ? 0xF0152B33 : 0xCC0A151B);
            gui.outline(kx, ky, kw, 9, owned ? 0xAAC6A268 : 0x554D6164);
            gui.centeredText(font, keyLabel, sx + SLOT_SIZE / 2, ky + 1, owned ? SkillChoiceTheme.GOLD_BRIGHT : SkillChoiceTheme.MUTED);
        }
    }

    private static String chooseDisplayPotion(LocalPlayer player, int bloodCount, int manaCount, int bloodTicks, int manaTicks) {
        if (bloodCount <= 0 && manaCount > 0) return "mana_pill";
        if (manaCount <= 0) return "blood_pill";
        boolean canBlood = bloodTicks <= 0 && player.getHealth() < player.getMaxHealth();
        double maxMana = ClientDataHolder.attrValue(ModAttributes.MAX_MANA.value().getDescriptionId());
        var data = ClientDataHolder.get();
        boolean canMana = manaTicks <= 0 && data != null && maxMana > 0 && data.mana() < maxMana;
        if (canMana && !canBlood) return "mana_pill";
        if (canBlood && canMana) {
            float hpRatio = player.getMaxHealth() > 0f ? player.getHealth() / player.getMaxHealth() : 1f;
            float mpRatio = (float) (data.mana() / maxMana);
            if (mpRatio + 0.15f < hpRatio && hpRatio > 0.75f) return "mana_pill";
        }
        return "blood_pill";
    }

    public static String keyCap(KeyMapping binding) {
        if (binding == null || binding.isUnbound()) return "";
        String raw = binding.getTranslatedKeyMessage().getString();
        return raw.length() <= 4 ? raw : raw.substring(0, 3);
    }
}
