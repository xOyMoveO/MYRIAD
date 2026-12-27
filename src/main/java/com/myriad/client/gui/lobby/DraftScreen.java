package com.myriad.client.gui.lobby;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.client.LobbyClient;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.astral.AstralButton;
import com.myriad.client.hud.SkillIcon;
import com.myriad.client.hud.SkillTooltipDescriptions;
import com.myriad.client.overlay.CharacterPortrait;
import com.myriad.game.Faction;
import com.myriad.game.ai.AiHeroPool;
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
    private final HeroFilters filters = new HeroFilters();
    private final HeroJournal journal = HeroJournal.get();
    private final HeroStage stage = new HeroStage();
    private final List<RoleButton> buttons = new ArrayList<>();
    private int page, pages, margin, unit, top, side, bar, gridY, cell, capacity;
    private float scale;
    private boolean dirty, refocus, conflict;
    private Button confirm, show, guide;
    private List<CharacterType> roles;
    private String previous = "", locked = "";
    private long visualStart;
    private int visualDuration;
    private List<Seat> compositionSeats = List.of();
    private Component analysis = Component.empty();

    public DraftScreen() { super(Component.translatable("screen.myriad.pick.title")); }
    @Override public boolean isPauseScreen() { return false; }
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
        int btnW = (width - 2 * margin - 9) / 4;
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
        int filterW = Math.min(Math.round(98 * scale), width / 5);
        action(margin, bar, filterW, label(filters.key()), false, () -> {
            filters.next(); page = 0; rebuildWidgets();
        });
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
                false, () -> { journal.composition = !journal.composition; journal.save(); rebuildWidgets(); });
        action(margin, margin / 2 + 3, side, label("skip"), false, () -> {
            visualDuration = 0;
            stage.skip();
            com.myriad.client.audio.InterfaceAudio.skipHero();
        });
        update(LobbyClient.snapshot());
    }

    private boolean canLock(Snapshot s) {
        var self = me(s);
        return self != null && self.role().isEmpty() && self.id().toString().equals(s.picker())
                && !s.preselected().isBlank() && owner(s, s.preselected()) == null;
    }
    private void update(Snapshot s) {
        var self = me(s);
        if (self == null) { confirm.active = show.active = guide.active = false; return; }
        confirm.active = canLock(s);
        boolean withdraw = !self.shownRole().isBlank() && (self.shownRole().equals(s.preselected()) || s.preselected().isBlank());
        show.active = self.role().isEmpty() && (withdraw || !s.preselected().isBlank() && owner(s, s.preselected()) == null);
        show.setMessage(draft(withdraw ? "unshow_pick" : "show_pick"));
        guide.active = preview(s) != null;
        if (!previous.isEmpty() && s.preselected().isEmpty() && self.role().isEmpty() && owner(s, previous) != null)
            conflict = true;
        if (!s.preselected().isEmpty() || !self.role().isEmpty()) conflict = false;
        if (!s.preselected().isEmpty() && !previous.equals(s.preselected())) {
            visualStart = MenuMotion.nowMs();
            visualDuration = 1000;
        }
        previous = s.preselected();
        if (!locked.equals(self.role())) {
            locked = self.role();
            if (!locked.isEmpty()) {
                visualStart = MenuMotion.nowMs();
                visualDuration = 2000;
                stage.play(true);
            }
        }
        if (!s.seats().equals(compositionSeats)) {
            compositionSeats = s.seats();
            analysis = analyze(s, self);
        }
        for (var b : buttons) b.update(s, self);
    }

    @Override public void tick() {
        var s = LobbyClient.snapshot();
        if (s == null || !s.participant() || s.picker().isEmpty()) { onClose(); return; }
        if (dirty) { dirty = false; refocus = true; page = 0; rebuildWidgets(); }
        else update(s);
    }
    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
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

    private static Component analyze(Snapshot s, Seat self) {
        boolean front = false, damage = false, burst = false, support = false, control = false;
        for (var seat : s.seats()) {
            if (!seat.faction().equals(self.faction())) continue;
            String id = seat.role().isEmpty() ? seat.shownRole() : seat.role();
            if (id.isBlank()) continue;
            var role = AiHeroPool.roleOfId(id);
            front |= role.isFrontline();
            damage |= role == AiHeroPool.Role.RANGED_DPS || role == AiHeroPool.Role.BRUISER;
            burst |= role == AiHeroPool.Role.MAGE || role == AiHeroPool.Role.ASSASSIN;
            support |= role == AiHeroPool.Role.SUPPORT;
            for (var skill : FirstGroupSkills.candidates(id)) {
                String description = skill.description();
                control |= description.contains("击退") || description.contains("禁锢") || description.contains("眩晕")
                        || description.contains("击飞") || description.contains("冰冻") || description.contains("麻痹");
            }
        }
        var result = Component.empty();
        for (String key : List.of("front", "damage", "burst", "control", "support")) {
            boolean covered = switch (key) {
                case "front" -> front;
                case "damage" -> damage;
                case "burst" -> burst;
                case "control" -> control;
                default -> support;
            };
            result.append(label(key).copy().append(Component.literal(covered ? " ✓   " : " –   "))
                    .withStyle(style -> style.withColor(covered ? Astral.JADE : Astral.MUTED)));
        }
        return result;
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
            drawEntrance(g, display, mid, top + unit, center, bar - top - unit * 2 - 4);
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
        else if (journal.composition) Astral.label(g, analysis, mid, bar - unit / 2, center, scale, Astral.WHITE);
        if (roles.isEmpty()) g.centeredText(font, label("empty"), mid, gridY + 6, Astral.MUTED);
        if (hero != null) {
            int size = Math.min(unit, (width / 2 - 32) / 8);
            for (var a : FirstGroupSkills.candidates(hero.getId())) {
                int x = mid - size * 4 + size * a.index();
                SkillIcon.drawArtwork(g, font, x, bar, size - 1, a);
                if (mx >= x && mx < x + size && my >= bar && my < bar + size)
                    g.setComponentTooltipForNextFrame(font, List.of(Component.literal(SkillTooltipDescriptions.abilityName(a)),
                            Component.literal(SkillTooltipDescriptions.previewSummary(a))), mx, my);
            }
        }
        super.extractRenderState(g, mx, my, partial);
    }

    /** Short cosmetic motifs use only the acknowledged role. They never gate input or alter the pick token. */
    private void drawEntrance(GuiGraphicsExtractor g, CharacterType hero, int mid, int y, int w, int h) {
        if (!Astral.motion() || visualDuration == 0 || h < 45) return;
        float t = (MenuMotion.nowMs() - visualStart) / (float) visualDuration;
        if (t >= 1) return;
        int budget = com.myriad.client.state.ClientPreferences.Option.UI_PARTICLES.value() / 6;
        int rgb = switch (hero) {
            case TIANXING, YIKE -> 0x71B9FF;
            case HANZE, CENDU -> 0x9BECFF;
            case QINGLUO, SULAN -> 0x67EABD;
            case XUANCHEN, YINGXIAO -> 0x836EC9;
            case FENJUE, CHIXIAO, HUZUO -> 0xFF6950;
            case YINZHE, JIE, LINGYUAN -> 0xBBA4FF;
            default -> 0xFFD488;
        };
        int alpha = Math.round(240 * (1 - t));
        int color = (alpha << 24) | rgb;
        g.enableScissor(mid - w / 2, y, mid + w / 2, y + h);
        for (int k = 0; k < budget; k++) {
            double a = k * 2.4 + t * 1.7;
            float radius = (float) Math.min(w * .42, h * .54) * (.6f + .55f * t);
            int px = mid + (int) (Math.cos(a) * radius);
            int py = y + h / 2 + (int) (Math.sin(a) * radius * .8);
            int length = Math.max(4, h / 14);
            g.pose().pushMatrix().translate(px, py).rotate((float) a);
            switch (hero) {
                case TIANXING -> {
                    g.fill(0, 0, length, 1, color);
                    g.fill(length - 1, -3, length, 1, color);
                    g.fill(length, -3, length * 2, -2, color);
                }
                case HANZE -> {
                    g.fill(-length / 2, -1, length / 2, 1, color);
                    g.fill(-1, -length / 2, 1, length / 2, color);
                }
                case QINGLUO, SULAN -> {
                    g.fill(-length / 2, 0, length, 1, color);
                    g.fill(0, -2, length / 2, 2, color);
                }
                case XUANCHEN -> {
                    g.fill(-length / 2, -2, length, 2, color);
                    g.fill(length + 2, 1, length + 4, 3, color);
                }
                default -> g.fill(0, -1, length, 1, color);
            }
            g.pose().popMatrix();
        }
        g.disableScissor();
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
            Component status = seat.ai() ? Component.literal(seat.aiTag()) : role == null
                    ? Component.translatable(picking ? "screen.myriad.pick.selecting" : "screen.myriad.pick.unselected")
                    : locked ? Component.translatable(role.nameKey()) : draft("shown_tag", Component.translatable(role.nameKey()));
            var name = Component.literal(seat.name());
            Astral.label(g, name, tx + room / 2, y + row / 4, room, Math.min(scale, row / 24f), Astral.WHITE);
            Astral.label(g, status, tx + room / 2, y + 3 * row / 4 - 2, room, Math.min(scale, row / 24f), Astral.GOLD);
            if (mx >= x && mx < x + side && my >= y && my < y + row)
                g.setComponentTooltipForNextFrame(font, List.of(name, status), mx, my);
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
