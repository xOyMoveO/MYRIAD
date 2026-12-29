package com.myriad.client.gui.lobby;

import com.myriad.client.gui.polish.ButtonSkin;
import com.myriad.client.gui.polish.ButtonSkin.Face;
import com.myriad.client.LobbyClient;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.polish.PageArt;
import com.myriad.client.gui.polish.PanelScreen;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.client.gui.polish.PolishDraw;
import net.minecraft.client.gui.screens.Screen;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.astral.UiSounds;
import com.myriad.network.LobbyNetworking.Snapshot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/** Owned by its screen. The queue may be acknowledged after init, or change while an offer is open. */
public final class QueueStrip extends Button {
    private long token;
    private int seconds = -1, position;
    private String mode = "";
    private Component shortText = Component.empty();

    public QueueStrip(int right, int y, int width, int height) {
        super(right - width, y, width, height, Component.empty(), button -> ((QueueStrip) button).expand(), DEFAULT_NARRATION);
        refresh();
    }

    static boolean queued(Snapshot row) {
        return row != null && row.position() > 0 && !row.participant() && !"realm_clear".equals(row.reason());
    }

    static boolean canLeave(Snapshot row, long displayedToken) {
        return queued(row) && row.queueToken() == displayedToken;
    }

    private void expand() {
        var mc = Minecraft.getInstance();
        if (visible && active && canLeave(LobbyClient.snapshot(), token))
            mc.gui.setScreen(new Details(mc.gui.screen(), token));
    }

    private static final class Details extends PanelScreen {
        private final Screen parent;
        private final long ticket;
        private int x,y,w;
        Details(Screen parent,long token) {
            super(Component.translatable("lobby.myriad.queue"), PanelAudio.Scene.LOBBY);
            this.parent=parent;
            ticket=token;
        }
        @Override public void onClose() { minecraft.gui.setScreen(parent); }
        @Override public void tick() { if (!canLeave(LobbyClient.snapshot(),ticket)) onClose(); }
        @Override protected void buildPanel() {
            w=Math.min(348,width-16);
            x=(width-w)/2;
            y=(height-148)/2;
            place("collapse",ui.button(x+10,y+116,w/2-14,21,Component.translatable("myriad.queue.collapse"),
                    Kind.SECONDARY,this::onClose));
            place("leave",ui.button(x+w/2+4,y+116,w/2-14,21,HeroArchiveScreen.label("decline"),Kind.DANGER,()->{
                if (canLeave(LobbyClient.snapshot(),ticket)) LobbyClient.send("leave","");
                onClose();
            }));
        }
        @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float dt) {
            var s=LobbyClient.snapshot();
            if (!canLeave(s,ticket)) return;
            art.draw(g,width,height,PageArt.Theme.AI);
            PolishDraw.panel(g,x,y,w,148);
            PolishDraw.text(g,title,x+12,y+10,w-24,PolishDraw.GOLD);
            PolishDraw.text(g,Component.translatable("myriad.queue.status",s.queuedArena(),s.count(),s.capacity(),
                    s.position(),s.waitedSeconds()),x+12,y+31,w-24,PolishDraw.TEXT);
            PolishDraw.progress(g,x+12,y+46,w-24,4,(double)s.count()/Math.max(1,s.capacity()),PolishDraw.JADE);
            var cause=LobbyClient.party().waitingForFit() ? Component.translatable("myriad.queue.fit")
                    : s.reason().isEmpty()?Component.translatable("myriad.queue.waiting")
                    : Component.translatable("lobby.myriad.reason."+s.reason());
            PolishDraw.wrapped(g,cause,x+12,y+59,w-24,30,PolishDraw.JADE);
            PolishDraw.wrapped(g,HeroArchiveScreen.label("queuedHint"),x+12,y+90,w-24,24,PolishDraw.MUTED);
            super.extractRenderState(g,mx,my,dt);
        }
    }

    public void refresh() {
        var row = LobbyClient.snapshot();
        visible = active = Minecraft.getInstance().player != null && queued(row);
        if (!visible) return;
        token = row.queueToken();
        String arena = row.queuedArena().isBlank() ? row.arena() : row.queuedArena();
        if (row.waitedSeconds() == seconds && row.position() == position && mode.equals(arena)) return;
        seconds = Math.max(0, row.waitedSeconds());
        position = row.position();
        mode = arena;
        String time = (seconds / 60) + ":" + (seconds % 60 < 10 ? "0" : "") + seconds % 60;
        setMessage(Component.translatable("lobby.myriad.queue_strip", mode, position, time));
        shortText = Component.translatable("lobby.myriad.queue_strip_short", mode, time);
        setTooltip(Tooltip.create(getMessage()));
    }

    @Override public void playDownSound(net.minecraft.client.sounds.SoundManager sounds) { UiSounds.confirm.run(); }

    @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float dt) {
        int x = getX(), y = getY(), w = getWidth(), h = getHeight();
        boolean focus = isHoveredOrFocused();
        int tint = focus ? Astral.GOLD : Astral.accent();
        ButtonSkin.draw(g,Face.FIELD,x,y,w,h,active,focus,false,
                isHovered() && Minecraft.getInstance().mouseHandler.isLeftPressed(),isFocused());
        var full = Astral.body(getMessage());
        var shown = Minecraft.getInstance().font.width(full) <= w - 8 ? full : Astral.body(shortText);
        Astral.label(g, shown, x + w/2, y + h/2, w - 8, Math.max(1, h/18f), focus ? Astral.WHITE : tint);
    }
}
