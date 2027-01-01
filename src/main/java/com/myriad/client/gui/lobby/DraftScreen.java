package com.myriad.client.gui.lobby;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.client.LobbyClient;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.astral.AstralButton;
import com.myriad.client.hud.SkillIcon;
import com.myriad.client.hud.SkillTooltipDescriptions;
import com.myriad.client.hud.TermHints;
import com.myriad.client.gui.choice.SkillChoiceLayout.Box;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.input.KeyEvent;
import com.myriad.client.overlay.CharacterPortrait;
import com.myriad.game.Faction;
import com.myriad.network.LobbyNetworking.Seat;
import com.myriad.network.LobbyNetworking.Snapshot;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import static com.myriad.client.gui.lobby.HeroArchiveScreen.label;

/** A single shared pool. A click preselects privately, separate actions publish intent and lock. */
public final class DraftScreen extends Screen {
    private Button pass;
    private final HeroFilters filters = new HeroFilters();
    private final HeroJournal journal = HeroJournal.get();
    private final HeroStage stage = new HeroStage();
    private final List<RoleButton> buttons = new ArrayList<>();
    private final List<SkillButton> skillButtons = new ArrayList<>();
    private DraftSkillPreview skillPreview;
    private DraftSkillPreviewLayout previewLayout;
    private Box previewAnchor;
    private int previewScroll;
    private int page, pages, margin, unit, top, side, bar, gridY, cell, capacity;
    private float scale;
    private boolean dirty, refocus, conflict;
    private Button confirm, show, guide;
    private List<CharacterType> roles;
    private String previous = "", locked = "";
    private List<Seat> compositionSeats = List.of();
    private Component analysis = Component.empty();

    public DraftScreen() { super(Component.translatable("screen.myriad.pick.title")); }
    @Override public boolean isPauseScreen() { return false; }

    // Keep live voice lines inside the stage, above the composition strip and all clickable cards.
    public int captionWidth() { return Math.max(24, width - 2 * (side + margin) - 30); }
    public int captionBottom() { return bar - unit - 6; }
    private Component draft(String key, Object... args) {
        return Component.translatable("lobby.myriad.draft." + key, args);
    }
    private Seat me(Snapshot s) {
        if (s == null || minecraft.player == null) return null;
        for (var member : s.seats()) if (member.id().equals(minecraft.player.getUUID())) return member;
        return null;
    }
    private static Seat owner(Snapshot s, String id) {
        if (s == null || id.isEmpty()) return null;
        for (var member : s.seats()) if (member.role().equals(id)) return member;
        return null;
    }
    private CharacterType preview(Snapshot s) {
        var self = me(s);
        if (self == null) return null;
        return CharacterType.byId(self.role().isEmpty() ? s.preselected() : self.role());
    }
    private void changePage(int amount) {
        int next = Math.clamp(page + amount, 0, pages - 1);
        if (next != page) { page = next; rebuildWidgets(); }
    }
    private Button action(int x, int y, int w, Component name, boolean primary, Runnable press) {
        return addRenderableWidget(new AstralButton(x, y, w, unit, name, primary, press));
    }
    @Override protected void init() {
        scale = Math.clamp(Math.min(width / 650f, height / 370f), 1f, 2.5f);
        unit = Math.round(scale * 19);
        margin = Math.max(5, width / 42);
        side = Math.clamp(width * 19 / 100, 65, Math.max(72, width / 4));
        top = unit + margin / 2 + 10;
        int y = height - unit - 6;
        cell = Math.clamp(width / 18, 24, (int) (43 * scale));
        capacity = Math.max(1, (width - margin * 2 - unit * 2 - 6) / cell);
        roles = filters.matches();
        pages = Math.max(1, Math.ceilDiv(roles.size(), capacity));
        page = Math.min(page, pages - 1);
        gridY = y - cell - 4;
        bar = gridY - unit - 4;
        int btnW = (width - 2 * margin - 12) / 5;
        action(margin, y, btnW, Component.translatable("gui.back"), false, this::onClose);
        guide = action(margin + btnW + 3, y, btnW, draft("guide"), false, () -> {
            var role = preview(LobbyClient.snapshot());
            if (role != null) minecraft.setScreenAndShow(new HeroArchiveScreen(this, role));
        });
        confirm = action(margin + (btnW + 3) * 2, y, btnW, draft("lock"), true, () -> {
            var s = LobbyClient.snapshot();
            if (canLock(s)) LobbyClient.send("lock", s.preselected());
        });
        show = action(margin + (btnW + 3) * 3, y, btnW, draft("show_pick"), false, () -> {
            var s = LobbyClient.snapshot();
            var self = me(s);
            if (self != null && self.role().isEmpty()) {
                boolean withdraw = !self.shownRole().isEmpty()
                        && (s.preselected().isBlank() || s.preselected().equals(self.shownRole()));
                LobbyClient.send("show_pick", withdraw ? "" : s.preselected());
            }
        });
        pass=action(margin+(btnW+3)*4,y,btnW,RoomClient.t("pass"),false,()->{
            if (RoomClient.canPass()) LobbyClient.send("pass","");
        });
        int filterW = Math.min(Math.round(98 * scale), width / 5);
        addRenderableWidget(filters.button(margin, bar, filterW, unit,
                () -> { page = 0; rebuildWidgets(); }));
        action(margin + filterW + 2, bar, unit, Component.literal("×"), false, () -> {
            filters.clear(); page = 0; rebuildWidgets();
        }).setTooltip(Tooltip.create(label("reset")));
        int boxW = Math.min(width / 4, (int) (130 * scale));
        var search = addRenderableWidget(new EditBox(font, width - margin - boxW, bar, boxW, unit, label("search")));
        search.setHint(label("search"));
        search.setMaxLength(32);
        search.setValue(filters.search);
        search.setResponder(v -> { filters.search = v; dirty = true; });
        if (refocus) { setFocused(search); refocus = false; }
        action(margin, gridY + (cell - unit) / 2, unit, Component.literal("‹"), false, () -> changePage(-1)).active = page > 0;
        action(width - margin - unit, gridY + (cell - unit) / 2, unit, Component.literal("›"), false,
                () -> changePage(1)).active = page + 1 < pages;
        buttons.clear();
        int start = margin + unit + 4;
        for (int n = 0; n < capacity && page * capacity + n < roles.size(); n++) {
            var role = roles.get(page * capacity + n);
            buttons.add(addRenderableWidget(new RoleButton(role, start + n * cell)));
        }
        action(width - margin - side, margin / 2 + 3, side, label(journal.composition ? "hideTips" : "showTips"),
                false, () -> { journal.composition = !journal.composition; journal.save(); rebuildWidgets(); })
                .setTooltip(Tooltip.create(label("teamLegend")));
        action(margin, margin / 2 + 3, side, label("skip"), false, () -> {
            stage.skip();
            com.myriad.client.audio.InterfaceAudio.skipHero();
        });
        skillButtons.clear();
        skillPreview = null;
        previewLayout = null;
        previewAnchor = null;
        previewScroll = 0;
        for (int index = 0; index < 8; index++) {
            var icon = DraftSkillPreviewLayout.icon(width, unit, bar, index);
            skillButtons.add(addRenderableWidget(new SkillButton(index, icon)));
        }
        update(LobbyClient.snapshot());
    }

    private boolean canLock(Snapshot s) {
        var self = me(s);
        return self != null && self.role().isEmpty() && self.id().toString().equals(s.picker())
                && !s.preselected().isBlank() && owner(s, s.preselected()) == null;
    }
    private void update(Snapshot s) {
        var self = me(s);
        var hero = preview(s);
        for (var button : skillButtons) button.update(hero);
        if (self == null) { confirm.active = show.active = guide.active = false; return; }
        pass.active=RoomClient.canPass() && self.id().toString().equals(s.picker());
        boolean again=RoomClient.snapshot()!=null && RoomClient.snapshot().passed();
        var tip=RoomClient.t(pass.active?"pass":"noPass").copy().withColor(Astral.GOLD);
        tip.append("\n").append(RoomClient.t(pass.active?"passHint":again?"passed":self.id().toString().equals(s.picker())?
                "last":"ownTurn").copy().withColor(Astral.MUTED));
        if (pass.active) for (var teammate:s.seats()) {
            if (teammate.id().equals(self.id()) || !teammate.faction().equals(self.faction()) || !teammate.role().isEmpty()) continue;
            tip.append("\n").append(RoomClient.t("nextPick",SeatMarks.display(teammate.name())).copy().withColor(Astral.JADE));
            break;
        }
        pass.setTooltip(Tooltip.create(tip));
        confirm.active = canLock(s);
        boolean withdraw = !self.shownRole().isBlank() && (self.shownRole().equals(s.preselected()) || s.preselected().isBlank());
        show.active = self.role().isEmpty() && (withdraw || !s.preselected().isBlank() && owner(s, s.preselected()) == null);
        show.setMessage(draft(withdraw ? "unshow_pick" : "show_pick"));
        guide.active = preview(s) != null;
        if (!previous.isEmpty() && s.preselected().isEmpty() && self.role().isEmpty() && owner(s, previous) != null)
            conflict = true;
        if (!s.preselected().isEmpty() || !self.role().isEmpty()) conflict = false;
        if (!s.preselected().isEmpty() && !previous.equals(s.preselected())) {
            stage.play(false);
        }
        boolean previewChanged = !previous.equals(s.preselected());
        previous = s.preselected();
        if (!locked.equals(self.role())) {
            locked = self.role();
            if (!locked.isEmpty()) {
                stage.play(true);
            }
        }
        if (previewChanged || !s.seats().equals(compositionSeats)) {
            compositionSeats = s.seats();
            analysis = DraftComposition.of(s.seats(), self, s.preselected()).summary();
        }
        for (var b : buttons) b.update(s, self);
    }

    @Override public void tick() {
        var s = LobbyClient.snapshot();
        if (s == null || !s.participant() || s.picker().isEmpty()) { onClose(); return; }
        if (dirty) { dirty = false; refocus = true; page = 0; rebuildWidgets(); }
        else update(s);
    }
    @Override public boolean keyPressed(KeyEvent event) {
        if (previewLayout != null && previewLayout.maxScroll() > 0
                && (minecraft.hasAltDown() || skillButtons.stream().anyMatch(b -> b.visible && b.isFocused()))
                && (event.key() == InputConstants.KEY_PAGEUP || event.key() == InputConstants.KEY_PAGEDOWN)) {
            int step = Math.max(12, previewLayout.body().h() - font.lineHeight);
            previewScroll = Math.clamp(previewScroll + (event.key() == InputConstants.KEY_PAGEUP ? -step : step),
                    0, previewLayout.maxScroll());
            return true;
        }
        return super.keyPressed(event);
    }

    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (previewLayout != null && previewAnchor != null && dy != 0
                && (previewAnchor.contains(x, y) || previewLayout.panel().contains(x, y))
                && (minecraft.hasAltDown() || skillButtons.stream().anyMatch(b -> b.visible && b.isFocused()))) {
            previewScroll = Math.clamp(previewScroll - (int) Math.round(dy * 24), 0, previewLayout.maxScroll());
            return true;
        }
        if (y >= bar && dy != 0) { changePage(dy > 0 ? -1 : 1); return true; }
        return super.mouseScrolled(x, y, dx, dy);
    }
    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (event.x() > side + margin && event.x() < width - side - margin && event.y() > top && event.y() < bar) {
            stage.yaw += dx * 2;
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
        var s = LobbyClient.snapshot();
        var self = me(s);
        if (self == null) return;
        var mine = Faction.byId(self.faction());
        var hero = preview(s);
        var display = hero == null ? journal.showcase() : hero;
        boolean illustration = display == CharacterType.TIANXING && hero == null;
        Astral.scene(g, illustration ? "thunder" : "starfield", width, height);
        int mid = width / 2, center = width - 2 * (side + margin) - 8;
        if (!illustration) {
            stage.draw(g, display, mid - center / 2, top + unit, center, bar - top - unit * 2 - 4);
        }
        var name = Component.translatable(display.nameKey());
        if (hero == null) name.append("  ·  ").append(Component.translatable("screen.myriad.choose.preview"));
        else if (self.role().isEmpty()) {
            if (self.shownRole().equals(s.preselected())) name = Component.translatable("lobby.myriad.draft.shown_tag", name);
            else name.append("  ·  ").append(draft("private"));
        }
        int labelWidth = Math.min(center, Math.round(font.width(name) * scale * 1.1f) + 10);
        g.fill(mid - labelWidth / 2, top, mid + labelWidth / 2, top + unit, 0xAC091729);
        Astral.label(g, Astral.heading(name), mid, top + unit / 2, labelWidth - 6, scale * 1.1f, Astral.GOLD);
        g.fillGradient(0, 0, width, top + 8, 0xE6081125, 0x00081125);
        g.fillGradient(0, bar - unit * 2, width, height, 0x00081125, 0xF7081125);
        for (var picker : s.seats()) {
            if (!picker.id().toString().equals(s.picker())) continue;
            var turn = picker.id().equals(self.id()) ? Component.translatable("screen.myriad.pick.your_turn", s.pickSeconds())
                    : Component.translatable("screen.myriad.pick.turn", picker.name(), Faction.byId(picker.faction()).displayName(),
                    s.pickSeconds());
            var round = draft("round", s.seats().indexOf(picker) + 1, s.seats().size());
            Astral.label(g, round.copy().append("   ").append(turn), mid, margin / 2 + unit / 2 + 3, center, scale, Astral.WHITE);
        }
        team(g, s, mine, margin, mx, my);
        team(g, s, mine == Faction.GUARDIAN ? Faction.DESTRUCTION : Faction.GUARDIAN, width - side - margin, mx, my);
        if (conflict) Astral.label(g, Component.translatable("message.myriad.queue_preselection_taken"), mid,
                bar - unit / 2, center, scale, Astral.RED);
        else if (journal.composition) {
            Astral.label(g, analysis, mid, bar - unit / 2, center, scale, Astral.WHITE);
            if (Math.abs(mx - mid) < center / 2 && my >= bar - unit && my < bar)
                g.setTooltipForNextFrame(font.split(label("teamLegend"), Math.min(210, width / 2)), mx, my);
        }
        if (roles.isEmpty()) g.centeredText(font, label("empty"), mid, gridY + 6, Astral.MUTED);
        for (var button : skillButtons) button.update(hero);
        super.extractRenderState(g, mx, my, partial);
        drawSkillPreview(g, hero, mx, my);
    }

    private void drawSkillPreview(GuiGraphicsExtractor g, CharacterType hero, int mx, int my) {
        previewLayout = null;
        previewAnchor = null;
        if (hero == null) {
            skillPreview = null;
            previewScroll = 0;
            return;
        }
        // Same Alt anchor as the term hints: the cursor can move into the card without losing it.
        int ax = minecraft.hasAltDown() ? TermHints.anchorX() : mx;
        int ay = minecraft.hasAltDown() ? TermHints.anchorY() : my;
        SkillButton target = null;
        for (var b : skillButtons) {
            if (b.visible && b.box().contains(ax, ay)) {
                target = b;
                break;
            }
        }
        if (target == null) {
            for (var b : skillButtons) if (b.visible && b.isFocused()) { target = b; break; }
        }
        if (target == null || target.ability == null) {
            skillPreview = null;
            previewScroll = 0;
            return;
        }
        var skill = target.ability;
        int panelWidth = DraftSkillPreviewLayout.panelWidth(width);
        if (skillPreview == null || !skillPreview.matches(skill, panelWidth)) {
            skillPreview = new DraftSkillPreview(font, skill, panelWidth);
            previewScroll = 0;
        }
        previewAnchor = target.box();
        previewLayout = skillPreview.layout(width, bar, previewAnchor);
        previewScroll = Math.clamp(previewScroll, 0, previewLayout.maxScroll());
        skillPreview.draw(g, previewLayout, previewScroll);
    }

    /** Local preview only: keyboard focus or pointer hover never selects a branch or sends a packet. */
    private final class SkillButton extends Button {
        private final int index;
        private com.myriad.character.ability.AbilitySkill ability;

        SkillButton(int index, Box box) {
            super(box.x(), box.y(), box.w(), box.h(), Component.empty(), button -> {}, DEFAULT_NARRATION);
            this.index = index;
        }

        Box box() { return new Box(getX(), getY(), getWidth(), getHeight()); }

        void update(CharacterType hero) {
            var next = hero == null ? null : FirstGroupSkills.node(hero.getId(), index);
            if (next != ability) {
                ability = next;
                setMessage(ability == null ? Component.empty() : Component.literal(SkillTooltipDescriptions.abilityName(ability)));
            }
            active = visible = ability != null;
        }

        @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float partial) {
            if (ability == null) return;
            var b = box();
            SkillIcon.drawArtwork(g, font, b.x(), b.y(), b.w() - 1, ability);
            if (isHoveredOrFocused()) g.outline(b.x(), b.y(), b.w(), b.h(), Astral.GOLD);
        }
    }

    private void team(GuiGraphicsExtractor g, Snapshot s, Faction faction, int x, int mx, int my) {
        int count = (int) s.seats().stream().filter(p -> p.faction().equals(faction.getName())).count();
        if (count == 0) return;
        int row = Math.min((bar - top - unit - 2) / count, (int) (42 * scale));
        Astral.label(g, faction.displayName(), x + side / 2, top + unit / 2, side, scale, faction.argb());
        int y = top + unit;
        for (var seat : s.seats()) {
            if (!seat.faction().equals(faction.getName())) continue;
            boolean picking = seat.id().toString().equals(s.picker());
            boolean locked = !seat.role().isBlank();
            var role = CharacterType.byId(locked ? seat.role() : seat.shownRole());
            int size = Math.max(8, row - 8), tx = x + size + 6, room = side - size - 10;
            g.fill(x, y, x + side, y + row - 2, picking ? 0xEF0D595E : 0xDF091931);
            g.outline(x, y, side, row - 2, picking ? Astral.GOLD : faction.argb());
            if (role != null) CharacterPortrait.draw(g, role, x + 3, y + 3, size, locked ? 1 : .72f);
            else Astral.label(g, Component.literal("?"), x + size / 2 + 3, y + row / 2 - 1, size, scale, Astral.MUTED);
            Component status = seat.ai() ? RoomScreen.aiLabel(seat.aiTag()) : role == null
                    ? Component.translatable(picking ? "screen.myriad.pick.selecting" : "screen.myriad.pick.unselected")
                    : locked ? Component.translatable(role.nameKey()) : draft("shown_tag", Component.translatable(role.nameKey()));
            var name = Component.literal(seat.ai()?seat.name().replaceFirst("^\\[AI] ",""):seat.name());
            SeatMarks.name(g,name,tx+room/2,y+row/4,room,Math.min(scale,row/24f),seat.ai()?SeatMarks.BOT:null);
            Astral.label(g, status, tx + room / 2, y + 3 * row / 4 - 2, room, Math.min(scale, row / 24f), Astral.GOLD);
            if (mx>=x && mx<x+side && my>=y && my<y+row) {
                var bot=seat.ai()?RoomScreen.tagBot(seat.aiTag()):null;
                var info=status.copy().withColor(Astral.JADE);
                if (bot!=null && !bot.assist().isDefault()) info.append(RoomScreen.breakdown(bot,false));
                g.setComponentTooltipForNextFrame(font,List.of(name.copy().withColor(Astral.GOLD),info),mx,my);
            }
            y += row;
        }
    }

    private final class RoleButton extends HallButton {
        private final CharacterType hero;
        private Seat lockedBy;
        RoleButton(CharacterType role, int x) {
            super(x, gridY, cell - 2, cell - 2, Component.translatable(role.nameKey()), false,
                    () -> LobbyClient.send("preselect", role.getId()));
            hero = role;
            setTooltip(Tooltip.create(getMessage()));
        }
        void update(Snapshot s, Seat self) {
            var player = owner(s, hero.getId());
            if (lockedBy != player) {
                lockedBy = player;
                setTooltip(Tooltip.create(player == null ? getMessage() : label("taken", getMessage(), player.name())));
            }
            active = player == null && self.role().isEmpty();
            selected = hero.getId().equals(s.preselected());
        }
        @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float partial) {
            int x = getX(), y = getY(), size = getWidth();
            int color = selected ? Astral.GOLD : isHoveredOrFocused() ? Astral.JADE : 0xFF4E6279;
            if (lockedBy != null) color = Faction.byId(lockedBy.faction()).argb();
            g.fill(x, y, x + size, y + size, color);
            CharacterPortrait.draw(g, hero, x + 1, y + 1, size - 2, lockedBy == null ? 1 : .46f);
            if (lockedBy != null) Astral.icon(g, "lock", x + size / 4, y + size / 4, size / 2);
        }
    }
}
