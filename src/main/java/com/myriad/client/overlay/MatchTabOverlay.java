package com.myriad.client.overlay;

import com.myriad.client.ClientDataHolder;
import com.myriad.client.hud.BattleScore;
import com.myriad.client.XianxiaUiSkin;
import com.myriad.network.payload.MatchTabPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import java.util.Comparator;
import java.util.List;

public final class MatchTabOverlay {
    private static MatchTabPayload snapshot;
    private static net.minecraft.client.multiplayer.ClientLevel snapshotLevel;
    public static List<MatchTabPayload.Entry> players(){return snapshot!=null && snapshotLevel==Minecraft.getInstance().level?snapshot.players():List.of();}
    public static long elapsedTicks() {
        return snapshot != null && snapshotLevel == Minecraft.getInstance().level ? snapshot.elapsedTicks() : -1;
    }
    private static BattleScore crystalScore;

    public static BattleScore crystalScore() {
        return snapshotLevel == Minecraft.getInstance().level ? crystalScore : null;
    }

    public static void update(MatchTabPayload packet) {
        snapshot = packet;
        snapshotLevel = Minecraft.getInstance().level;
        crystalScore = BattleScore.crystal(packet);
    }

    public static void clear() { snapshot = null; snapshotLevel = null; crystalScore = null; }
    public static boolean active() {
        var mc = Minecraft.getInstance();
        // 对局开始前保留原版 Tab：只显示当前在线玩家，不显示阵营、角色、经济和战绩。
        // 本方法同时被 PlayerTabOverlayMixin 用来决定是否隐藏原版列表。
        var phase = ClientDataHolder.phase();
        boolean matchTab = com.myriad.client.duel.DuelClient.active() || phase == com.myriad.game.GameManager.Phase.PLAYING
                || phase == com.myriad.game.GameManager.Phase.ENDED;
        return ClientDataHolder.modEnabled() && matchTab && mc.player != null
                && mc.gui.screen() == null && mc.options.keyPlayerList.isDown();
    }
    public static void render(GuiGraphicsExtractor gui, Font font) { render(gui, font, 0); }
    public static void render(GuiGraphicsExtractor gui, Font font, int top) {
        if (!active() || com.myriad.client.gui.lobby.RoomClient.observerTab()) return;
        draw(gui,font,snapshotLevel == Minecraft.getInstance().level ? snapshot : null, top);
    }
    public static void preview(GuiGraphicsExtractor gui, Font font) {
        if (!players().isEmpty()) { draw(gui,font,snapshot); return; }
        draw(gui,font,new MatchTabPayload(7440,0,List.of(
                new MatchTabPayload.Entry(new java.util.UUID(0,1),"Aster","tianxing",1,6,2,1,4,820,-1),
                new MatchTabPayload.Entry(new java.util.UUID(0,2),"Echo","shuo",2,6,1,2,3,780,-1))));
    }
    public static int panelHeight() {
        int left=0,right=0,waiting=0;
        for (var e : players()) {
            if (e.faction()==1) left++;
            else if (e.faction()==2) right++;
            else waiting++;
        }
        return 66+Math.max(1,Math.max(left,right))*25+waiting*12;
    }
    private static void draw(GuiGraphicsExtractor gui,Font font,MatchTabPayload data) {
        draw(gui, font, data, 0);
    }

    private static void draw(GuiGraphicsExtractor gui, Font font, MatchTabPayload data, int reserved) {
        List<MatchTabPayload.Entry> entries = data == null ? List.of() : data.players();
        var left = entries.stream().filter(e -> e.faction() == 1).sorted(Comparator.comparing(MatchTabPayload.Entry::name)).toList();
        var right = entries.stream().filter(e -> e.faction() == 2).sorted(Comparator.comparing(MatchTabPayload.Entry::name)).toList();
        var waiting = entries.stream().filter(e -> e.faction() == 0).toList();
        int rows = Math.max(1, Math.max(left.size(), right.size()));
        int h = 66 + rows * 25 + waiting.size() * 12;
        float scale = Math.min(1F, Math.min((gui.guiWidth()-16)/480F, (gui.guiHeight()-24)/(float)h));
        var pose = gui.pose();
        float top = 12 * scale;
        if (reserved > 0 && pose.m11() > 0) {
            top = Math.max(top, (reserved - pose.m21()) / pose.m11());
            float available = (gui.guiHeight() - 4 - pose.m21()) / pose.m11() - top;
            scale = Math.min(scale, Math.max(1, available) / h);
        }
        int x = 0, y = 0;
        gui.pose().pushMatrix().translate((gui.guiWidth() - 480*scale)/2, top).scale(scale);
        XianxiaUiSkin.tabPanel(gui,x,y,480,h);
        gui.fill(x+239,y+8,x+240,y+35+rows*25,0xFF82805E);
        title(gui,font,Component.translatable("faction.myriad.guardian").getString(),x+120,y+10,com.myriad.game.Faction.GUARDIAN.argb());
        title(gui,font,Component.translatable("faction.myriad.destruction").getString(),x+360,y+10,com.myriad.game.Faction.DESTRUCTION.argb());
        int leftGold = left.stream().mapToInt(MatchTabPayload.Entry::gold).sum();
        int rightGold = right.stream().mapToInt(MatchTabPayload.Entry::gold).sum();
        title(gui,font,Component.translatable("tab.myriad.team_gold", leftGold).getString(),x+120,y+21,0xFFFFD570);
        title(gui,font,Component.translatable("tab.myriad.team_gold", rightGold).getString(),x+360,y+21,0xFFFFD570);
        boolean showRespawns = ClientDataHolder.phase() == com.myriad.game.GameManager.Phase.PLAYING;
        long now = data == null ? 0 : data.serverTick();
        column(gui, font, left, x+10, y+32, showRespawns, now);
        column(gui, font, right, x+250, y+32, showRespawns, now);
        int bottom=y+35+rows*25;
        for(var e:waiting) { title(gui,font,e.name(),x+240,bottom,0xFFAAB4C2); bottom+=12; }
        String time = data == null || data.elapsedTicks()<0 ? Component.translatable("tab.myriad.waiting").getString()
                : Component.translatable("tab.myriad.time", formatTime(data.elapsedTicks())).getString();
        if (data != null && data.aiBanner() != null && !data.aiBanner().isBlank()) {
            time = time + "  |  " + data.aiBanner();
        }
        gui.fill(x+28,bottom-3,x+452,bottom-2,0xFF82805E);
        title(gui,font,font.plainSubstrByWidth(time, 440),x+240,bottom+7,0xFFFFD570);
        gui.pose().popMatrix();
    }
    public static String formatTime(long ticks) {
        long seconds=Math.max(0,ticks)/20;
        return String.format(java.util.Locale.ROOT,"%02d:%02d",seconds/60,seconds%60);
    }
    private static void column(GuiGraphicsExtractor g, Font f, List<MatchTabPayload.Entry> entries,
                               int x, int y, boolean showRespawns, long now) {
        for (var entry : entries) {
            var role = com.myriad.character.CharacterType.byId(entry.character());
            if (!CharacterPortrait.draw(g, role, x, y + 1, 18, 1)) {
                g.fill(x, y + 1, x + 18, y + 19, 0xFF26323A);
                g.centeredText(f, "—", x + 9, y + 6, 0xFF9DB1C8);
            }
            var score = "K/D/A " + entry.kills() + "/" + entry.deaths() + "/" + entry.assists();
            var gold = Component.translatable("tab.myriad.gold_short", entry.gold()).getString();
            var respawn = showRespawns && entry.respawnTick() >= 0
                    ? Component.translatable("tab.myriad.respawn", entry.respawnSeconds(now)).getString() : "";
            int right = x + 220;
            int scoreX = right - f.width(score);
            int goldX = right - f.width(gold);
            int respawnX = respawn.isEmpty() ? scoreX : scoreX - 6 - f.width(respawn);
            boolean mark=entry.ai() || !entry.aiTag().isBlank();
            var display=entry.ai()?entry.name().replaceFirst("^\\[AI] ",""):entry.name();
            var name=f.plainSubstrByWidth(display,Math.max(0,respawnX-x-28-(mark?12:0)));
            g.text(f,name,x+22,y,0xFFF4F4F4);
            if (mark) (entry.ai() ? com.myriad.client.gui.lobby.SeatMarks.BOT : com.myriad.client.gui.lobby.SeatMarks.TAKEOVER).draw(g,x+25+f.width(name),y);
            g.text(f, score, scoreX, y, 0xFFE2C587);
            if (!respawn.isEmpty()) g.text(f, respawn, respawnX, y, 0xFFFFA295);
            g.text(f, gold, goldX, y + 11, 0xFFFFD570);
            // Avoid repeating character name for AI rows (whose name is already "[AI] <Hero>").
            String sub;
            int subColor = 0xFF9DB1C8;
            if (entry.ai() || !entry.aiTag().isBlank()) {
                sub = entry.aiTag() != null && !entry.aiTag().isBlank() ? com.myriad.client.gui.lobby.RoomClient.localizedTag(entry.aiTag()) : "AI";
                if (sub.contains("%")) subColor = 0xFFF2B649;
            } else {
                sub = role == null ? "—" : Component.translatable("character.myriad." + role.getId()).getString();
            }
            String level = " · Lv." + entry.level();
            int roleWidth = Math.max(0, goldX - x - 28 - f.width(level));
            g.text(f, f.plainSubstrByWidth(sub, roleWidth) + level, x + 22, y + 11, subColor);
            y += 25;
        }
    }
    private static void title(GuiGraphicsExtractor g,Font f,String s,int x,int y,int c) { g.text(f,s,x-f.width(s)/2,y,c); }
}
