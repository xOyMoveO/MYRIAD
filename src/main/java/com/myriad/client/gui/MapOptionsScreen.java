package com.myriad.client.gui;

import com.myriad.client.ClientDataHolder;
import com.myriad.client.gui.lobby.LobbyTheme;
import com.myriad.client.overlay.MatchTabOverlay;
import com.myriad.client.render.MapPalette;
import com.myriad.client.state.ClientPreferences;
import com.myriad.client.state.ClientPreferences.Filter;
import com.myriad.client.state.ClientPreferences.Option;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** A private draft. Closing the screen without Apply never edits the HUD or player filters. */
public final class MapOptionsScreen extends Screen {
    private final Screen parent;
    private final EnumMap<Option,Integer> draft = new EnumMap<>(Option.class);
    private final LinkedHashMap<UUID,Filter> people = new LinkedHashMap<>();
    private final String[] colors = new String[2];
    private int page, first, left, top, w, h;
    private static final List<Option> LAYERS = List.of(Option.MAP_FRAME, Option.MAP_OPACITY, Option.MAP_PORTRAITS,
            Option.MAP_ROTATE, Option.MAP_HEALTH, Option.MAP_ULT, Option.MAP_TIMERS, Option.MAP_LOW,
            Option.MAP_AI, Option.TEAM_SIGNALS);

    public MapOptionsScreen(Screen parent) {
        super(label("title"));
        this.parent = parent;
        for (var o : Option.values()) if (o.page == 5 || LAYERS.contains(o)) draft.put(o, o.value());
        colors[0] = hex(Option.MAP_ALLY.value());
        colors[1] = hex(Option.MAP_ENEMY.value());
        people.putAll(ClientPreferences.get().filters());
        var mc = net.minecraft.client.Minecraft.getInstance();
        var data = ClientDataHolder.get();
        if (data != null && mc.player != null) for (var p : MatchTabOverlay.players()) {
            if (p.faction() == data.factionId() && !mc.player.getUUID().equals(p.id()))
                people.putIfAbsent(p.id(), new Filter(p.name(), false, false));
        }
    }

    private static Component label(String key, Object... args) {
        return Component.translatable("myriad.map_options." + key, args);
    }
    private static String hex(int value) { return String.format(Locale.ROOT, "%06X", value); }

    private void button(Component name, int x, int y, int width, Runnable action) {
        addRenderableWidget(LobbyTheme.button(x, y, width, 16, name, b -> action.run()));
    }

    @Override protected void init() {
        clearWidgets();
        w = Math.min(width - 12, 390);
        h = Math.min(height - 8, 224);
        left = (width - w) / 2;
        top = (height - h) / 2;
        int third = (w - 20) / 3;
        for (int i = 0; i < 3; i++) {
            int index = i;
            button(label("page" + i), left + 6 + i*(third + 4), top + 19, third,
                    () -> { page = index; first = 0; init(); });
        }
        int x = left+7, y = top+40, half = (w-18)/2, bottom = top+h-21;
        if (page == 0) {
            int gap = Math.clamp((h-62)/5, 17, 24);
            for (int i=0; i<LAYERS.size(); i++) {
                var option = LAYERS.get(i);
                int value = draft.get(option);
                var title = option == Option.MAP_AI ? label("ai" + value)
                        : label(option.name().toLowerCase(Locale.ROOT), option.max == 1
                            ? Component.translatable(value == 1 ? "options.on" : "options.off") : value);
                button(title, x + i%2*(half+4), y + i/2*gap, half, () -> {
                    int step = option == Option.MAP_PORTRAITS ? 25 : option == Option.MAP_OPACITY ? 20 : 1;
                    draft.put(option, value + step > option.max ? option.min : value + step);
                    init();
                });
            }
        } else if (page == 1) {
            int mode = draft.get(Option.MAP_PALETTE);
            button(label("palette"+mode), x, y, w-14, () -> { draft.put(Option.MAP_PALETTE, (mode+1)%5); init(); });
            for (int i=0; i<2; i++) {
                int index=i;
                var field = addRenderableWidget(new EditBox(font,x + i*(half+4),y+39,half,16,label("color"+i)));
                field.setMaxLength(6);
                field.setValue(colors[i]);
                field.setResponder(v -> colors[index]=v);
                field.setEditable(mode == 4);
            }
        } else {
            int rows = Math.max(1,(h-85)/19);
            var ids = new ArrayList<>(people.keySet());
            first = Math.clamp(first, 0, Math.max(0, ids.size()-rows));
            for (int i=first; i<Math.min(ids.size(),first+rows); i++) {
                UUID id = ids.get(i);
                Filter f = people.get(id);
                int row = y+(i-first)*19;
                button(label(f.mute() ? "unmute" : "mute"), left+w-130, row, 60,
                        () -> { people.put(id,new Filter(f.name(),!f.mute(),f.hide())); init(); });
                button(label(f.hide() ? "show" : "hide"), left+w-67, row, 60,
                        () -> { people.put(id,new Filter(f.name(),f.mute(),!f.hide())); init(); });
            }
            if (ids.size() > rows) {
                button(Component.literal("▲"), x,bottom-19,42,() -> { first-=rows; init(); });
                button(Component.literal("▼"), x+45,bottom-19,42,() -> { first+=rows; init(); });
            }
        }
        button(Component.translatable("gui.cancel"), x, bottom, half, this::onClose);
        button(label("apply"), x+half+4, bottom, half, () -> {
            if (draft.get(Option.MAP_PALETTE) == 4 && !valid()) { page=1; init(); return; }
            if (valid()) {
                draft.put(Option.MAP_ALLY, Integer.parseInt(colors[0],16));
                draft.put(Option.MAP_ENEMY, Integer.parseInt(colors[1],16));
            }
            ClientPreferences.get().applyMap(draft,people);
            onClose();
        });
    }

    private boolean valid() { return colors[0].matches("[a-fA-F0-9]{6}") && colors[1].matches("[a-fA-F0-9]{6}"); }

    @Override public void onClose() { minecraft.gui.setScreen(parent); }

    @Override public void extractRenderState(GuiGraphicsExtractor gui, int mx, int my, float dt) {
        LobbyTheme.panel(gui,false,left,top,w,h);
        gui.centeredText(font,title,width/2,top+6,LobbyTheme.GOLD);
        if (page == 1) {
            int mode=draft.get(Option.MAP_PALETTE);
            for (int i=0; i<2; i++) {
                int x=left+7+i*((w-18)/2+4);
                gui.text(font,label("color"+i),x,top+65,LobbyTheme.TEXT);
                int color=MapPalette.color(mode,i==0,valid()?Integer.parseInt(colors[0],16):0,valid()?Integer.parseInt(colors[1],16):0);
                gui.fill(x,top+100,x+(w-18)/2,top+106,color);
            }
            gui.centeredText(font,label(valid() ? "hint" : "invalid"),width/2,top+111,LobbyTheme.JADE);
        } else if (page == 2) {
            if (people.isEmpty()) gui.centeredText(font,label("empty"),width/2,top+53,LobbyTheme.MUTED);
            int i=0;
            for (var entry : people.entrySet()) {
                int row=i++-first;
                if (row<0 || row>=Math.max(1,(h-85)/19)) continue;
                String line=entry.getValue().name()+" · "+entry.getKey().toString().substring(0,4);
                gui.text(font,font.plainSubstrByWidth(line,w-144),left+9,top+44+row*19,LobbyTheme.TEXT);
            }
        }
        super.extractRenderState(gui,mx,my,dt);
    }
}
