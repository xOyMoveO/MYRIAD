package com.myriad.client.overlay;

import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.hud.HudLayoutConfig;
import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.MyriadClient;
import com.myriad.character.FirstGroupSkills;
import com.myriad.game.GameManager;
import com.myriad.mixin.client.GuiGraphicsExtractorAccessor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.scores.DisplaySlot;

public final class KeyHintOverlay {
    private static final int MARGIN = 10;
    private static final int GAP = 6;
    private static final int CAP_HEIGHT = 15;
    private static final int CAP_PADDING = 5;
    private static final int LABEL_COLOR = 0xFFF3E7D1;
    private static final int DIM_COLOR = 0xFFC7C3AE;
    private static final int ACCENT = 0xFFE6CB8D;
    private static final List<SkillHint> SKILLS = List.of(
            new SkillHint(MyriadClient.KEY_SKILL_Q, InputConstants.KEY_1, 1),
            new SkillHint(MyriadClient.KEY_SKILL_W, InputConstants.KEY_2, 2),
            new SkillHint(MyriadClient.KEY_SKILL_E, InputConstants.KEY_3, 3),
            new SkillHint(MyriadClient.KEY_SKILL_R, InputConstants.KEY_4, 4));

    private KeyHintOverlay() {}

    public enum Hint {
        INFO("screen.myriad.info.title", MyriadClient.KEY_INFO),
        LOBBY("hud.myriad.key_hints.menu", MyriadClient.KEY_LOBBY);

        public final String label;
        final KeyMapping binding;

        Hint(String label, KeyMapping binding) {
            this.label = label;
            this.binding = binding;
        }
    }

    public record SkillHint(KeyMapping binding, int suggestion, int slot) {
        Component name() {
            return slot == 4 ? text("ultimate") : text("skill", slot);
        }
    }

    private record Line(FormattedCharSequence text, int color) {}

    public static Hint current(Minecraft mc) {
        if (mc.player == null || mc.level == null || mc.getConnection() == null
                || mc.gui.hud.isHidden() || mc.gui.screen() != null || mc.gui.overlay() != null
                || !mc.player.isAlive() || mc.player.isSpectator() || playerListOpen(mc)) return null;
        var lobby = LobbyClient.snapshot();
        var pick = ClientDataHolder.pickState();
        boolean legacySeat = pick != null && pick.myFaction() != null && !pick.myFaction().isBlank();
        if (LobbyClient.drafting() || LobbyClient.preparationSeconds() >= 0
                || legacySeat && (pick.state() == 0 || pick.countdownTick() >= 0)) return null;
        var data = ClientDataHolder.currentPlayerSnapshot(mc);
        var latest = ClientDataHolder.get();
        GameManager.Phase phase = ClientDataHolder.phase();
        if (phase == GameManager.Phase.ENDED || latest != null && (latest.combatPreparing()
                || latest.buffs().getOrDefault("hero_respawn", 0) > 0)) return null;
        if (data != null && data.modEnabled() && data.combatActive() && data.health() > 0
                && FirstGroupSkills.active(data.characterId())) return Hint.INFO;
        if (ClientDataHolder.modEnabled() && lobby != null && !lobby.participant() && !lobby.training()
                && phase == GameManager.Phase.WAITING && (latest == null || !latest.combatActive() && !latest.training()))
            return Hint.LOBBY;
        return null;
    }

    private static boolean playerListOpen(Minecraft mc) {
        if (!mc.options.keyPlayerList.isDown()) return false;
        if (MatchTabOverlay.active()) {
            return ClientDataHolder.inGame() && HudLayoutConfig.state(HudLayoutConfig.Element.TAB).visible();
        }
        return !mc.isLocalServer() || mc.getConnection().getListedOnlinePlayers().size() > 1
                || mc.level.getScoreboard().getDisplayObjective(DisplaySlot.LIST) != null;
    }

    public static Component keyName(KeyMapping binding) {
        return binding.isUnbound() ? text("unbound") : binding.getTranslatedKeyMessage();
    }

    public static List<SkillHint> unboundSkills() {
        return SKILLS.stream().filter(slot -> slot.binding().isUnbound()).toList();
    }

    public static boolean hotbarConflict(Options options, SkillHint slot) {
        var recommended = InputConstants.Type.KEYBOARD.getOrCreate(slot.suggestion());
        for (KeyMapping binding : options.keyHotbarSlots) {
            if (binding.matches(recommended)) return true;
        }
        return false;
    }

    public static Component otherConflict(Options options, SkillHint slot) {
        var recommended = InputConstants.Type.KEYBOARD.getOrCreate(slot.suggestion());
        for (KeyMapping binding : options.keyMappings) {
            if (binding.matches(recommended) && binding != options.keySpectatorHotbar
                    && binding != options.keySpectatorOutlines && binding != options.keyToggleSpectatorShaderEffects
                    && !Arrays.asList(options.debugKeys).contains(binding)) {
                return text("key_conflict", slot.slot(), Component.translatable(binding.getName()));
            }
        }
        return null;
    }

    public static void render(GuiGraphicsExtractor gui, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        Hint hint = current(mc);
        if (hint == null) return;
        Font font = mc.font;
        Component action = Component.translatable(hint.label);
        Component key = keyName(hint.binding);
        int cap = font.width(key) + 2 * CAP_PADDING;
        int rowWidth = font.width(action) + GAP + cap;
        float scale = com.myriad.client.hud.HudGeometry.viewportScale(gui.guiWidth(), gui.guiHeight());
        int right = gui.guiWidth() - MARGIN;
        int available = right - MARGIN;
        int scaledRowW = (int) Math.ceil(rowWidth * scale);
        int scaledCapH = (int) Math.ceil(CAP_HEIGHT * scale);
        if (scaledRowW > available) return;
        var occupied = occupied(gui);
        if ("shuo".equals(com.myriad.client.ClientDataHolder.characterId()) && mc.options.getCameraType().isFirstPerson()) {
            int y=gui.guiHeight()*3/5;
            occupied.add(new ScreenRectangle(gui.guiWidth()/2,y,gui.guiWidth()/2,gui.guiHeight()-y));
        }
        if (hint == Hint.INFO && renderWithSkills(gui, mc, action, key, rowWidth, cap, right, available, occupied, scale)) return;
        int top = findTop(right - scaledRowW, right, gui.guiHeight() - MARGIN, scaledCapH, occupied);
        if (top >= 0) {
            gui.pose().pushMatrix();
            gui.pose().translate(right, top);
            gui.pose().scale(scale);
            drawRow(gui, font, hint, action, key, 0, 0, cap);
            gui.pose().popMatrix();
        }
    }

    private static boolean renderWithSkills(GuiGraphicsExtractor gui, Minecraft mc, Component action, Component key,
            int rowWidth, int cap, int right, int available, List<ScreenRectangle> occupied, float scale) {
        List<SkillHint> missing = unboundSkills();
        if (missing.isEmpty()) return false;
        Font font = mc.font;
        int wrap = Math.min((int) Math.floor(available / Math.max(0.5f, scale)), 230);
        List<Line> lines = new ArrayList<>();
        String recommendations = missing.stream().map(slot -> text("recommendation", slot.name(), slot.slot()).getString())
                .collect(Collectors.joining(text("separator").getString()));
        append(lines, font, text("missing", recommendations), wrap, ACCENT);
        int minimum = lines.size();
        append(lines, font, text("settings_path", Component.translatable("options.title"),
                Component.translatable("controls.title"), Component.translatable("controls.keybinds.title"),
                Component.translatable("key.category.myriad.keys")), wrap, DIM_COLOR);
        int withPath = lines.size();
        var conflicts = new ArrayList<String>();
        var hotbar = new ArrayList<String>();
        for (var slot : missing) {
            if (hotbarConflict(mc.options, slot)) hotbar.add(Integer.toString(slot.slot()));
            else {
                var conflict = otherConflict(mc.options, slot);
                if (conflict != null) conflicts.add(conflict.getString());
            }
        }
        if (!hotbar.isEmpty()) conflicts.addFirst(text("hotbar_conflict", String.join(" / ", hotbar)).getString());
        if (!conflicts.isEmpty()) append(lines, font,
                Component.literal(String.join(text("separator").getString(), conflicts)), wrap, DIM_COLOR);
        int lineHeight = font.lineHeight + 2;
        for (int count : new int[]{lines.size(), withPath, minimum}) {
            int width = rowWidth;
            for (int line = 0; line < count; line++) width = Math.max(width, font.width(lines.get(line).text()));
            int rise = count * lineHeight + GAP;
            int scaledW = (int) Math.ceil(width * scale);
            int scaledH = (int) Math.ceil((rise + CAP_HEIGHT) * scale);
            int top = findTop(right - scaledW, right, gui.guiHeight() - MARGIN, scaledH, occupied);
            if (top < 0) continue;
            gui.pose().pushMatrix();
            gui.pose().translate(right, top);
            gui.pose().scale(scale);
            for (int line = 0; line < count; line++) {
                Line label = lines.get(line);
                gui.text(font, label.text(), -font.width(label.text()), line * lineHeight, label.color());
            }
            drawRow(gui, font, Hint.INFO, action, key, rise, 0, cap);
            gui.pose().popMatrix();
            return true;
        }
        return false;
    }

    private static void append(List<Line> lines, Font font, Component label, int wrap, int color) {
        for (var part : font.split(label, wrap)) lines.add(new Line(part, color));
    }

    private static void drawRow(GuiGraphicsExtractor gui, Font font, Hint hint, Component action, Component key,
            int top, int right, int cap) {
        int left = right - cap;
        int baseline = top + (CAP_HEIGHT - font.lineHeight) / 2;
        boolean unbound = hint.binding.isUnbound();
        gui.fill(left, top, right, top + CAP_HEIGHT, unbound ? 0xAA776A50 : 0xD0A38354);
        gui.fill(left + 1, top + 1, right - 1, top + CAP_HEIGHT - 1, 0xE2263437);
        gui.text(font, action, left - GAP - font.width(action), baseline, LABEL_COLOR);
        gui.text(font, key, left + CAP_PADDING, baseline, unbound ? DIM_COLOR : LABEL_COLOR);
    }

    private static List<ScreenRectangle> occupied(GuiGraphicsExtractor gui) {
        GuiRenderState state = ((GuiGraphicsExtractorAccessor) gui).myriad$renderState();
        var result = new ArrayList<ScreenRectangle>();
        ScreenRectangle viewport = new ScreenRectangle(0, 0, gui.guiWidth(), gui.guiHeight());
        state.forEachElement(element -> addArea(result, viewport, element.bounds()), GuiRenderState.TraverseRange.ALL);
        state.forEachText(element -> addArea(result, viewport, element.bounds()));
        state.forEachItem(element -> addArea(result, viewport, element.bounds()));
        state.forEachPictureInPicture(element -> addArea(result, viewport, element.bounds()));
        return result;
    }

    private static void addArea(List<ScreenRectangle> result, ScreenRectangle viewport, ScreenRectangle bounds) {
        if (bounds == null || bounds.encompasses(viewport)) return;
        ScreenRectangle area = bounds.intersection(viewport);
        if (area != null && area.width() > 0 && area.height() > 0) result.add(area);
    }

    public static int findTop(int left, int right, int bottom, int height, List<ScreenRectangle> occupied) {
        while (bottom - height >= MARGIN) {
            int top = bottom - height;
            int next = bottom;
            for (var area : occupied) {
                if (left < area.right() + GAP && right + GAP > area.left()
                        && top < area.bottom() + GAP && bottom + GAP > area.top()) {
                    next = Math.min(next, area.top() - GAP);
                }
            }
            if (next == bottom) return top;
            bottom = next;
        }
        return -1;
    }

    private static Component text(String suffix, Object... args) {
        return Component.translatable("hud.myriad.key_hints." + suffix, args);
    }
}
