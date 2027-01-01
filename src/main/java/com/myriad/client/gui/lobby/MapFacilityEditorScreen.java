package com.myriad.client.gui.lobby;

import com.myriad.client.gui.astral.Dropdown;
import com.myriad.game.arena.MonsterType;
import com.myriad.network.NetworkSetup;
import com.myriad.network.Packets;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

/** 可视化地图设施编辑器：以玩家当前脚下方块为服务端落点。 */
public final class MapFacilityEditorScreen extends Screen {
    private static final int ROW_H = 31;
    private static final List<String> MONSTER_TYPES = buildMonsterTypes();

    private enum Tab {
        MAP("map"), VEINS("veins"), LANES("lanes"), TOWERS("towers"), FOUNTAINS("fountains"),
        BRUSHES("brushes"), MONSTERS("monsters");
        final String id;
        Tab(String id) { this.id = id; }
        Component label() { return Component.translatable("screen.myriad.map_editor.tab." + id); }
    }

    private List<NetworkSetup.MapFacilityEntry> entries;
    private Tab tab = Tab.MAP;
    private int scroll;
    private EditBox nameBox;
    private final List<Button> creates = new ArrayList<>();

    public static boolean validId(String id) { return id.matches("[A-Za-z0-9_-]{1,32}"); }

    private void validateId(String value) {
        draftName = value;
        boolean valid = validId(value);
        for (var b : creates) b.active = valid && !selectingArena;
        nameBox.setTextColor(valid || value.isEmpty() ? 0xFFE3F0ED : 0xFFFF967D);
    }
    private String draftName = "";
    private int monsterTypeIndex;
    private int panelX;
    private int panelY;
    private int panelW;
    private int panelH;
    private int listTop;
    private int visibleRows;
    private boolean selectingArena;
    private final long openedAtMs = MenuMotion.nowMs();

    private MapFacilityEditorScreen(List<NetworkSetup.MapFacilityEntry> entries) {
        super(Component.translatable("screen.myriad.map_editor.title"));
        this.entries = List.copyOf(entries);
    }

    public static void receive(List<NetworkSetup.MapFacilityEntry> entries) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.gui.screen() instanceof MapFacilityEditorScreen screen) {
            screen.entries = List.copyOf(entries);
            screen.selectingArena = false;
            if (screen.tab == Tab.VEINS && !screen.veinsAvailable()) screen.tab = Tab.MAP;
            screen.scroll = Math.min(screen.scroll, screen.maxScroll());
            screen.rebuild();
        } else if (minecraft.player != null) {
            minecraft.setScreenAndShow(new MapFacilityEditorScreen(entries));
        }
    }

    @Override
    protected void init() {
        panelW = Math.min(680, Math.max(296, width - 24));
        creates.clear();
        boolean hasForm = tab == Tab.BRUSHES || tab == Tab.MONSTERS;
        int listStart = hasForm ? 130 : 86;
        panelH = Math.min(Math.min(380, height - 10), listStart + 46 + Math.max(1, tabEntries().size()) * ROW_H);
        panelX = (width - panelW) / 2;
        panelY = (height - panelH) / 2;

        int tabGap = 3;
        int modeW = (panelW - 24) / 2;
        for (int i = 0; i < 2; i++) {
            String mode = i == 0 ? "5v5" : "3v3";
            boolean current = mode.equals(arenaId());
            Button modeButton = LobbyTheme.tabButton(panelX + 10 + i * (modeW + 4), panelY + 40, modeW, 18,
                    Component.translatable("arena.myriad." + mode), current, button -> selectArena(mode));
            if (!current) modeButton.active = mode.equals("5v5") || duelAvailable();
            addRenderableWidget(modeButton);
        }
        int tabW = (panelW - 20 - tabGap * (Tab.values().length - 1)) / Tab.values().length;
        int tabX = panelX + 10;
        for (Tab value : Tab.values()) {
            boolean selected = value == tab;
            Button tabButton = LobbyTheme.tabButton(tabX, panelY + 62, tabW, 18, value.label(), selected,
                    button -> switchTab(value));
            if (!selected) tabButton.active = value != Tab.VEINS || veinsAvailable();
            addRenderableWidget(tabButton);
            tabX += tabW + tabGap;
        }

        listTop = panelY + listStart;
        visibleRows = Math.max(1, (panelY + panelH - 42 - listTop) / ROW_H);
        scroll = Math.min(scroll, maxScroll());
        if (hasForm) { buildCreateForm(); validateId(draftName); nameBox.setResponder(this::validateId); }
        buildRowButtons();

        addRenderableWidget(LobbyTheme.button(panelX + panelW - 170, panelY + panelH - 27, 76, 19,
                Component.translatable("screen.myriad.map_editor.refresh"), button -> requestRefresh()));
        addRenderableWidget(LobbyTheme.button(panelX + panelW - 88, panelY + panelH - 27, 78, 19,
                Component.translatable("gui.myriad.cancel"), button -> onClose()));
    }

    private void buildCreateForm() {
        int x = panelX + 10;
        int y = panelY + 94;
        int inputW = Math.min(150, Math.max(90, panelW / 4));
        nameBox = new EditBox(font, x, y, inputW, 18,
                Component.translatable("screen.myriad.map_editor.name"));
        nameBox.setMaxLength(128);
        nameBox.setValue(draftName);
        addRenderableWidget(nameBox);
        if (tab == Tab.BRUSHES) {
            creates.add(addRenderableWidget(LobbyTheme.button(x + inputW + 6, y, 76, 18,
                    Component.translatable("screen.myriad.map_editor.corner1"),
                    button -> sendNew("brush", "", "corner1"))));
            creates.add(addRenderableWidget(LobbyTheme.button(x + inputW + 86, y, 76, 18,
                    Component.translatable("screen.myriad.map_editor.corner2"),
                    button -> sendNew("brush", "", "corner2"))));
        } else {
            addRenderableWidget(Dropdown.panelButton(x + inputW + 6, y, Math.min(170, panelW - inputW - 114), 18,
                    monsterTypeLabel(), MONSTER_TYPES.size(), monsterTypeIndex, i -> typeLabel(MONSTER_TYPES.get(i)),
                    i -> { monsterTypeIndex = i; rebuild(); }));
            creates.add(addRenderableWidget(LobbyTheme.primaryButton(panelX + panelW - 92, y, 82, 18,
                    Component.translatable("screen.myriad.map_editor.add_here"),
                    button -> sendNew("monster", MONSTER_TYPES.get(monsterTypeIndex), "set"))));
        }
    }

    private void buildRowButtons() {
        List<NetworkSetup.MapFacilityEntry> shown = visibleEntries();
        int right = panelX + panelW - (maxScroll() > 0 ? 18 : 13);
        for (int i = 0; i < shown.size(); i++) {
            NetworkSetup.MapFacilityEntry entry = shown.get(i);
            int y = listTop + i * ROW_H + 5;
            if (tab == Tab.BRUSHES) {
                addRenderableWidget(actionButton(Component.translatable("screen.myriad.map_editor.corner1"),
                        right - 169, y, 50, entry, "corner1"));
                addRenderableWidget(actionButton(Component.translatable("screen.myriad.map_editor.corner2"),
                        right - 115, y, 50, entry, "corner2"));
                addRenderableWidget(actionButton(Component.translatable("screen.myriad.map_editor.delete"),
                        right - 52, y, 52, entry, "remove"));
            } else if (tab == Tab.MONSTERS) {
                addRenderableWidget(actionButton(Component.translatable("screen.myriad.map_editor.move_here"),
                        right - 143, y, 78, entry, "set"));
                addRenderableWidget(actionButton(Component.translatable("screen.myriad.map_editor.delete"),
                        right - 52, y, 52, entry, "remove"));
            } else {
                addRenderableWidget(actionButton(Component.translatable("screen.myriad.map_editor.set_here"),
                        right - 143, y, 78, entry, "set"));
                addRenderableWidget(actionButton(Component.translatable("screen.myriad.map_editor.clear"),
                        right - 52, y, 52, entry, "clear"));
            }
        }
    }

    private Button actionButton(Component label, int x, int y, int w,
            NetworkSetup.MapFacilityEntry entry, String action) {
        boolean destructive = action.equals("clear") || action.equals("remove");
        Button.OnPress press = button -> {
            if (selectingArena) return;
            if (!destructive) {
                send(entry.category(), entry.id(), entry.meta(), action);
                return;
            }
            rememberInput();
            String arena = arenaId();
            var title = Component.translatable("myriad.ui.clear", label, Component.translatable("arena.myriad." + arena));
            var detail = rowTitle(entry).copy().append("\n").append(rowPosition(entry));
            minecraft.gui.setScreen(new com.myriad.client.gui.polish.ActionReview(this, title, detail, label, () -> {
                if (arena.equals(arenaId()) && entries.contains(entry)) send(entry.category(), entry.id(), entry.meta(), action);
            }));
        };
        Button control = destructive
                ? new com.myriad.client.gui.astral.AstralButton(x,y,w,18,label,false,null,press)
                        .material(com.myriad.client.gui.polish.ButtonSkin.Face.DANGER)
                : LobbyTheme.button(x, y, w, 18, label, press);
        control.active = !selectingArena && (!action.equals("clear") || entry.firstSet());
        return control;
    }

    private void switchTab(Tab next) {
        rememberInput();
        tab = next;
        scroll = 0;
        rebuild();
    }

    private void sendNew(String category, String meta, String action) {
        rememberInput();
        if (validId(draftName)) send(category, draftName, meta, action);
    }

    private void send(String category, String id, String meta, String action) {
        if (selectingArena && !category.equals("arena")) return;
        Packets.sendToServer(new NetworkSetup.MapFacilityActionPayload(category, id, meta, action));
    }

    private void selectArena(String mode) {
        selectingArena = true;
        for (var widget : children()) if (widget instanceof Button button) button.active = false;
        send("arena", mode, "", "select");
    }

    private void requestRefresh() {
        rememberInput();
        Packets.sendToServer(new NetworkSetup.RequestMapFacilityEditorPayload());
    }

    private void rememberInput() {
        if (nameBox != null) draftName = nameBox.getValue();
    }

    private void rebuild() {
        rememberInput();
        clearWidgets();
        init();
    }

    private List<NetworkSetup.MapFacilityEntry> tabEntries() {
        List<NetworkSetup.MapFacilityEntry> result = new ArrayList<>();
        for (NetworkSetup.MapFacilityEntry entry : entries) {
            boolean matches = switch (tab) {
                case MAP -> entry.category().equals("map_bound");
                case VEINS -> entry.category().equals("attribute_vein") || entry.category().equals("small_vein")
                        || entry.category().equals("large_vein");
                case LANES -> entry.category().equals("lane_path") || entry.category().equals("lane_corner");
                case TOWERS -> entry.category().equals("tower") || entry.category().equals("crystal");
                case FOUNTAINS -> entry.category().equals("fountain");
                case BRUSHES -> entry.category().equals("brush");
                case MONSTERS -> entry.category().equals("monster");
            };
            if (matches) result.add(entry);
        }
        return result;
    }

    private List<NetworkSetup.MapFacilityEntry> visibleEntries() {
        List<NetworkSetup.MapFacilityEntry> all = tabEntries();
        int from = Math.min(scroll, all.size());
        int to = Math.min(all.size(), from + visibleRows);
        return all.subList(from, to);
    }

    private int maxScroll() {
        return Math.max(0, tabEntries().size() - Math.max(1, visibleRows));
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double dx, double dy) {
        if (mouseX >= panelX && mouseX <= panelX + panelW && mouseY >= listTop
                && mouseY <= panelY + panelH - 34) {
            int next = Math.max(0, Math.min(maxScroll(), scroll - (int) Math.signum(dy)));
            if (next != scroll) {
                rememberInput();
                scroll = next;
                rebuild();
            }
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, dx, dy);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTick) {
        LobbyTheme.beginFloating(gui, openedAtMs, width, height);
        LobbyTheme.panel(gui, false, panelX, panelY, panelW, panelH);
        Component arenaTitle = Component.translatable("myriad.ui.config",
                Component.translatable("arena.myriad." + arenaId()));
        LobbyTheme.header(gui, font, panelX, panelY, panelW, arenaTitle, summary(), LobbyTheme.GOLD);
        BlockPos here = Minecraft.getInstance().player == null ? BlockPos.ZERO
                : Minecraft.getInstance().player.blockPosition();
        Component current = Component.translatable("screen.myriad.map_editor.current",
                here.getX(), here.getY(), here.getZ());
        gui.text(font, current, panelX + 12, panelY + 29, LobbyTheme.MUTED);
        if (tab == Tab.BRUSHES || tab == Tab.MONSTERS) {
            boolean bad = !draftName.isEmpty() && !validId(draftName);
            com.myriad.client.gui.astral.Astral.label(gui, Component.translatable(bad ? "myriad.ui.invalid"
                    : tab == Tab.BRUSHES ? "myriad.ui.create_brush" : "myriad.ui.create_monster"),
                    width / 2, panelY + 88, panelW - 24, 1, bad ? 0xFFFF967D : LobbyTheme.JADE);
            gui.text(font, Component.translatable("myriad.ui.existing"), panelX + 12, panelY + 117, LobbyTheme.GOLD);
        }
        List<NetworkSetup.MapFacilityEntry> shown = visibleEntries();
        int rowW = panelW - (maxScroll() > 0 ? 25 : 20);
        for (int i = 0; i < shown.size(); i++) {
            int y = listTop + i * ROW_H;
            boolean hover = mouseX >= panelX + 10 && mouseX < panelX + 10 + rowW
                    && mouseY >= y && mouseY < y + ROW_H - 3;
            LobbyTheme.subpanel(gui, panelX + 10, y, rowW, ROW_H - 3, hover);
            if (hover) {
                MenuMotion.drawRowHoverGlow(gui, panelX + 10, y, rowW, ROW_H - 3, LobbyTheme.GOLD);
            }
            NetworkSetup.MapFacilityEntry entry = shown.get(i);
            int space = rowW - (tab == Tab.BRUSHES ? 187 : 161);
            int center = panelX + 16 + space / 2;
            com.myriad.client.gui.astral.Astral.label(gui, rowTitle(entry), center, y + 8, space, 1, LobbyTheme.GOLD);
            com.myriad.client.gui.astral.Astral.label(gui, rowPosition(entry), center, y + 20, space, 1,
                    entry.firstSet() ? LobbyTheme.JADE : 0xFFFF9D6A);
        }
        int listH = Math.max(1, visibleRows * ROW_H - 3);
        LobbyTheme.scrollbar(gui, panelX + panelW - 13, listTop, listH, scroll, maxScroll(), visibleRows);
        LobbyTheme.divider(gui, panelX + 10, panelY + panelH - 32, panelW - 20);
        super.extractRenderState(gui, mouseX, mouseY, partialTick);
        if (maxScroll() > 0) {
            Component page = Component.translatable("screen.myriad.map_editor.scroll",
                    scroll + 1, tabEntries().size());
            gui.text(font, page, panelX + 12, panelY + panelH - 22, LobbyTheme.MUTED);
        }
        com.myriad.client.gui.astral.Astral.label(gui, Component.translatable("myriad.ui.facility"),
                width / 2, panelY + panelH - 38, panelW - 20, 1, 0xFFADBCC4);
        LobbyTheme.endFloating(gui);
    }

    private Component summary() {
        List<NetworkSetup.MapFacilityEntry> all = tabEntries();
        long configured = all.stream().filter(NetworkSetup.MapFacilityEntry::firstSet).count();
        if (tab == Tab.BRUSHES) {
            long complete = all.stream().filter(e -> e.firstSet() && e.secondSet()).count();
            return Component.translatable("screen.myriad.map_editor.summary_brush", complete, all.size());
        }
        return Component.translatable("screen.myriad.map_editor.summary", configured, all.size());
    }

    private String arenaId() {
        return entries.stream().filter(e -> e.category().equals("arena"))
                .map(NetworkSetup.MapFacilityEntry::id).findFirst().orElse("5v5");
    }

    private boolean duelAvailable() {
        return entries.stream().anyMatch(e -> e.category().equals("arena") && e.meta().equals("3v3"));
    }

    private boolean veinsAvailable() {
        return entries.stream().anyMatch(e -> e.category().equals("attribute_vein")
                || e.category().equals("small_vein"));
    }

    private Component rowTitle(NetworkSetup.MapFacilityEntry entry) {
        return switch (entry.category()) {
            case "map_bound" -> Component.translatable(
                    "screen.myriad.map_editor.map_corner_" + entry.id());
            case "attribute_vein", "small_vein" -> {
                String affinity = switch (entry.id()) {
                    case "1" -> "moon";
                    case "2" -> "fire";
                    case "3" -> "wood";
                    default -> "unknown";
                };
                yield Component.translatable("screen.myriad.map_editor.vein_" + affinity);
            }
            case "large_vein" -> Component.translatable("screen.myriad.map_editor.large_vein", entry.id());
            case "lane_path" -> {
                String[] p = entry.id().split(":");
                yield Component.translatable("screen.myriad.map_editor.lane_point",
                        Component.translatable("lane.myriad." + p[0]), p[1]);
            }
            case "lane_corner" -> Component.translatable("screen.myriad.map_editor.lane_corner",
                    Component.translatable("lane.myriad." + entry.id()));
            case "tower" -> {
                String[] p = entry.id().split(":");
                yield Component.translatable("screen.myriad.map_editor.tower",
                        Component.translatable("faction.myriad." + p[0]),
                        Component.translatable("lane.myriad." + p[1]), p[2]);
            }
            case "fountain" -> Component.translatable("screen.myriad.map_editor.fountain",
                    Component.translatable("faction.myriad." + entry.id()));
            case "crystal" -> Component.translatable("screen.myriad.map_editor.crystal",
                    Component.translatable("faction.myriad." + entry.id()));
            case "brush" -> Component.translatable("screen.myriad.map_editor.brush", entry.id());
            case "monster" -> Component.translatable("screen.myriad.map_editor.monster", entry.id(),
                    typeLabel(entry.meta()));
            default -> Component.literal(entry.id());
        };
    }

    private Component rowPosition(NetworkSetup.MapFacilityEntry entry) {
        Component first = entry.firstSet() ? Component.translatable("screen.myriad.map_editor.position",
                entry.x(), entry.y(), entry.z()) : Component.translatable("screen.myriad.map_editor.unset");
        if (!entry.category().equals("brush")) return first;
        Component second = entry.secondSet()
                ? Component.translatable("screen.myriad.map_editor.position", entry.x2(), entry.y2(), entry.z2())
                : Component.translatable("screen.myriad.map_editor.unset");
        return Component.translatable("screen.myriad.map_editor.brush_positions", first, second);
    }

    private Component monsterTypeLabel() {
        return typeLabel(MONSTER_TYPES.get(monsterTypeIndex));
    }

    private static Component typeLabel(String id) {
        if (id.equals("large_random")) {
            return Component.translatable("screen.myriad.map_editor.large_random");
        }
        MonsterType type = MonsterType.byId(id);
        return type == null ? Component.literal(id) : Component.translatable(type.getNameKey());
    }

    private static List<String> buildMonsterTypes() {
        List<String> result = new ArrayList<>();
        for (MonsterType type : MonsterType.values()) {
            if (type.canUseFixedSpawn()) result.add(type.getId());
        }
        result.add("large_random");
        return List.copyOf(result);
    }

    @Override public boolean isPauseScreen() { return false; }
}
