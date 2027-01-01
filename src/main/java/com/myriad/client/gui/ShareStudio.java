package com.myriad.client.gui;

import static com.myriad.client.gui.ResultView.tr;
import static com.myriad.client.gui.polish.PolishDraw.*;

import com.mojang.blaze3d.platform.NativeImage;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.ResultCard.Format;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.gui.polish.PageArt;
import com.myriad.client.gui.polish.PanelScreen;
import com.myriad.client.gui.polish.PolishButton;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.client.gui.polish.PolishMotion;
import java.awt.Desktop;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;

/** Explicit, local preview. An edit drops the previous image and disables saving synchronously. */
public final class ShareStudio extends PanelScreen {
    private record Preview(BufferedImage full, NativeImage thumbnail) {}
    private static final Identifier TEXTURE = Identifier.parse("myriad:result_card/preview");
    private final MatchResultsScreen owner;
    private final Format format;
    private boolean names, stats = true, kda = true, awards = true, large;
    private boolean busy, saving, closed, failed;
    private int version, left, column, gap, row, pw, ph;
    private long appeared;
    private Component status;
    private BufferedImage image;
    private PolishButton write, folder;

    ShareStudio(MatchResultsScreen parent, Format initial) {
        super(tr("studio"), PanelAudio.Scene.HISTORY);
        owner = parent;
        format = initial;
    }

    @Override protected void buildPanel() {
        gap = Math.clamp(width/65, 5, 12);
        column = Math.clamp(width/3, 124, 203);
        left = width - column - gap;
        row = Math.clamp((height-65)/7, 17, 29);
        int x = left+gap, w = column-2*gap, y = 32;
        place("names", ui.toggle(x,y,w,row-2,tr("names"),names, v -> { names = v; update(); }));
        place("kda", ui.toggle(x,y+row,w,row-2,Component.literal("K / D / A"),kda,v -> { kda=v; update(); }));
        place("stats", ui.toggle(x,y+2*row,w,row-2,tr("stats"),stats,v -> { stats=v; update(); }));
        place("awards", ui.toggle(x,y+3*row,w,row-2,tr("honors"),awards,v -> { awards=v; update(); }));
        place("4k", ui.toggle(x,y+4*row,w,row-2,tr("highres"),large,v -> { large=v; update(); }));
        folder = place("folder", ui.button(x,y+5*row,w,row-2,tr("folder"),Kind.SECONDARY,this::openFolder));
        write = place("write", ui.button(x,y+6*row,w,row-2,tr("png"),Kind.PRIMARY,this::save));
        place("back", ui.button(x,height-25,w,19,Component.translatable("gui.back"),Kind.SECONDARY,this::onClose));
        primary("names");
        folder.active = Files.isDirectory(directory());
        update();
    }

    private Path directory() { return minecraft.gameDirectory.toPath().resolve("myriad/exports"); }

    private void update() {
        version++;
        failed = false;
        write.setMessage(tr("png"));
        discard();
        write.active = false;
        status = tr("preparing");
        if (!busy && !closed) compose();
    }

    private void compose() {
        int generation = version;
        busy = true;
        var data = owner.card(format, names, kda, stats, awards, large ? 3840 : 1920);
        var resources = minecraft.getResourceManager();
        boolean uniform = minecraft.isEnforceUnicode();
        int limit = PageArt.lightweight() ? 640 : 1280;
        CompletableFuture.supplyAsync(() -> {
            try {
                var full = data.render(resources, uniform);
                int w = full.getWidth()*limit/data.edge(), h = full.getHeight()*limit/data.edge();
                var small = new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);
                var g = small.createGraphics();
                try {
                    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    g.drawImage(full,0,0,w,h,null);
                } finally { g.dispose(); }
                var nativeImage = new NativeImage(w,h,false);
                for (int y=0;y<h;y++) for (int x=0;x<w;x++) nativeImage.setPixel(x,y,small.getRGB(x,y));
                return new Preview(full,nativeImage);
            } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
        }, Util.ioPool()).whenCompleteAsync((preview, failure) -> {
            busy = false;
            if (closed || generation != version) {
                if (preview != null) preview.thumbnail.close();
                if (!closed) compose();
                return;
            }
            if (failure != null) {
                fail("render_fail");
                com.myriad.Myriad.LOGGER.warn("Unable to render local result image", failure);
                return;
            }
            pw = preview.thumbnail.getWidth();
            ph = preview.thumbnail.getHeight();
            minecraft.getTextureManager().register(TEXTURE, new DynamicTexture(() -> "MYRIAD card preview", preview.thumbnail));
            image = preview.full;
            write.active = !saving;
            appeared = MenuMotion.nowMs();
            status = Component.literal(image.getWidth()+" × "+image.getHeight()+"   PNG");
        },minecraft);
    }

    private void fail(String key) {
        failed = true;
        status = Component.literal("!  ").append(Component.translatable("myriad.ui." + key));
        write.setMessage(Component.translatable("myriad.ui.retry"));
        write.active = !saving;
    }

    private void save() {
        if (failed && image == null && !saving && !closed) { update(); return; }
        if (image == null || saving || closed) return;
        BufferedImage chosen = image;
        Path game = minecraft.gameDirectory.toPath();
        saving = true;
        failed = false;
        write.setMessage(tr("png"));
        write.active = false;
        status = tr("saving");
        CompletableFuture.supplyAsync(() -> {
            try { return ResultCard.save(game,chosen); }
            catch (IOException e) { throw new java.io.UncheckedIOException(e); }
        }, Util.ioPool()).whenCompleteAsync((path,error) -> {
            if (closed) return;
            saving = false;
            write.active = image != null;
            folder.active = Files.isDirectory(directory());
            if (error != null) {
                var cause = error;
                while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
                fail(cause instanceof java.nio.file.AccessDeniedException ? "denied" : "write_fail");
                com.myriad.Myriad.LOGGER.warn("Unable to save local result image", error);
            } else if (chosen == image) status = Component.translatable("myriad.ui.png", path.getFileName().toString());
        },minecraft);
    }

    private void openFolder() {
        Path dir = directory();
        CompletableFuture.runAsync(() -> {
            try { Desktop.getDesktop().open(dir.toFile()); }
            catch (IOException | RuntimeException error) { minecraft.execute(() -> { failed = true; status = tr("folder_manual"); }); }
        },Util.ioPool());
    }

    @Override public void extractBackground(GuiGraphicsExtractor g,int x,int y,float dt) {}
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float dt) {
        art.draw(g,width,height,PageArt.Theme.REPORT);
        panel(g,left,5,column,height-10);
        text(g,tr("studio"),left+gap,14,column-2*gap,GOLD);
        int room=left-3*gap;
        text(g,tr(format.label),gap+2,13,room,GOLD);
        com.myriad.client.gui.astral.Astral.label(g,status, gap+2+room/2,height-29,room,1, failed ? DANGER : JADE);
        text(g,tr(names?"named":"anonymous"),gap+2,height-18,room,names?GOLD:TEXT);
        if (image != null) {
            float scale = Math.min((float)room/pw,(float)(height-76)/ph);
            int w = Math.round(pw*scale), h = Math.round(ph*scale);
            int x=gap+(room-w)/2, y=29+(height-76-h)/2+Math.round(4*(1-PolishMotion.CARD.progress(appeared)));
            g.blit(RenderPipelines.GUI_TEXTURED,TEXTURE,x,y,0,0,w,h,pw,ph,pw,ph);
        }
        super.extractRenderState(g,mx,my,dt);
    }

    private void discard() {
        if (image != null) minecraft.getTextureManager().release(TEXTURE);
        image = null;
    }
    @Override public void removed() {
        closed = true;
        discard();
        super.removed();
    }
    @Override public void onClose() { minecraft.setScreenAndShow(owner); }
}
