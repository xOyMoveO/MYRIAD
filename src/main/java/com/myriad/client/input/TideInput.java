package com.myriad.client.input;

import com.myriad.MyriadClient;
import com.myriad.character.CharacterType;
import com.myriad.client.ClientDataHolder;
import com.myriad.network.Packets;
import com.myriad.network.payload.TideInputPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;

public final class TideInput {
    private static int sequence;
    private static Object owner;
    private TideInput() {}
    private static Object viewer;
    private static long expires, retreatUntil;
    private static com.myriad.character.skills.cendu.TideRange.Zone retreat;
    private static com.myriad.character.skills.cendu.TideRange.Zone zone;
    private static long rushUntil;
    private static float distance;
    private static final com.myriad.client.state.ClientPreferences.Option RANGE =
            com.myriad.client.state.ClientPreferences.Option.TIDE_RANGE;
    private static Object rushing;
    private static long lastActiveMs;
    public static boolean rushing() {
        var mc=Minecraft.getInstance();
        return mc.player!=null && mc.player==rushing && mc.level.getGameTime()<rushUntil;
    }

    public static void rush(long start) {
        rushing = Minecraft.getInstance().player;
        rushUntil = start + 6;
    }

    public static boolean hasActiveHint(long gameTime) {
        var mc = Minecraft.getInstance();
        return mc.player != null && viewer == mc.player && gameTime < expires && zone != null && distance > 0;
    }

    public static void hint(com.myriad.network.payload.AbilityVfxPayload packet) {
        var mc=Minecraft.getInstance();
        if (mc.player==null || packet.owner()!=mc.player.getId()) return;
        viewer=mc.player;
        if (packet.angle() >= com.myriad.character.skills.cendu.CenduVfx.RETREAT) {
            retreatUntil = packet.started()+packet.life();
            retreat = com.myriad.character.skills.cendu.TideRange.Zone.values()[(int)packet.angle()-com.myriad.character.skills.cendu.CenduVfx.RETREAT];
            return;
        }
        expires=packet.started()+packet.life();
        distance=packet.radius();
        zone=com.myriad.character.skills.cendu.TideRange.Zone.values()[(int)packet.angle()-com.myriad.character.skills.cendu.CenduVfx.HINT];
    }

    private static boolean holdsSpear(Minecraft mc) {
        return mc.player != null && mc.level != null && mc.player.isAlive() && !mc.gui.hud.isHidden()
                && "cendu".equals(ClientDataHolder.characterId())
                && mc.player.getMainHandItem().is(com.myriad.registry.ModItems.LIANGCHAO_SPEAR.get());
    }

    private static int withAlpha(int argb, float fade) {
        int base = (argb >>> 24) & 0xFF;
        int alpha = Math.clamp(Math.round(base * fade), 4, 255);
        return (alpha << 24) | (argb & 0x00FFFFFF);
    }

    public static void drawAtmosphere(net.minecraft.client.gui.GuiGraphicsExtractor gui) {
        var mc = Minecraft.getInstance();
        if (!holdsSpear(mc)) return;
        long remaining = rushUntil - mc.level.getGameTime();
        if (com.myriad.client.state.ClientPreferences.Option.TIDE_AIR.on() && rushing == mc.player && remaining > 0 && remaining <= 6) {
            int alpha = (int)(remaining * 11 * com.myriad.client.state.ClientPreferences.Option.VIGNETTE.value()/100);
            int depth = gui.guiHeight()/6;
            gui.fillGradient(0,0,gui.guiWidth(),depth,alpha<<24 | 0x06494e,0x0006494e);
            gui.fillGradient(0,gui.guiHeight()-depth,gui.guiWidth(),gui.guiHeight(),0x0050efde,alpha<<24 | 0x50efde);
        }
    }

    public static void draw(net.minecraft.client.gui.GuiGraphicsExtractor gui,net.minecraft.client.gui.Font font) {
        var mc=Minecraft.getInstance();
        if (!holdsSpear(mc) || !RANGE.on()) return;
        long gameTime = mc.level.getGameTime();
        int stacks = Math.clamp(ClientDataHolder.syncedCounter("g1_cendu_crest"), 0, 3);
        boolean full = stacks >= 3;
        int left = ClientDataHolder.buffTicks("g1_cendu_crest_time");
        int tipWindow = ClientDataHolder.buffTicks("g1_cendu_tip_window");
        boolean counter = tipWindow > 0;
        int queue = ClientDataHolder.buffTicks("g1_cendu_queue");
        int foot = ClientDataHolder.buffTicks("g1_cendu_foot");
        int shield = ClientDataHolder.buffTicks("g1_cendu_shield");
        int pbCd = ClientDataHolder.buffTicks("g1_cendu_pb_cd");
        int guard = ClientDataHolder.buffTicks("g1_cendu_guard");
        int evade = ClientDataHolder.buffTicks("g1_cendu_evade");
        int pursuit = ClientDataHolder.buffTicks("g1_cendu_pursuit");
        int flurry = ClientDataHolder.buffTicks("g1_cendu_flurry");
        boolean hasHint = viewer == mc.player && gameTime < expires && zone != null && distance > 0;
        boolean hasRetreat = viewer == mc.player && retreat != null && gameTime < retreatUntil
                && com.myriad.client.state.ClientPreferences.Option.TIDE_PREVIEW.on();

        boolean active = stacks > 0 || counter || queue > 0 || foot > 0 || shield > 0
                || guard > 0 || evade > 0 || pursuit > 0 || flurry > 0 || hasRetreat
                || owner == mc.player || ClientDataHolder.isChanneling()
                || mc.player.hurtTime > 0 || mc.player.isSwinging()
                || (hasHint && zone != com.myriad.character.skills.cendu.TideRange.Zone.MISS);
        long nowMs = net.minecraft.util.Util.getMillis();
        if (active) lastActiveMs = nowMs;
        float fade = active ? 1f
                : Math.clamp(1f - Math.max(0L, nowMs - lastActiveMs - 2000L) / 1500f * 0.70f, 0.30f, 1f);

        int x=gui.guiWidth()/2, y=gui.guiHeight()/2;
        if (stacks > 0) {
            for (int i = 0; i < 3; i++) {
                int px = x - 10 + i * 7;
                int pip = i < stacks ? (full ? 0xffffc16e : 0xff66e8de) : 0x77406569;
                gui.fill(px, y - 21, px + 6, y - 19, withAlpha(pip, fade));
            }
            if (left > 0) {
                int bar = Math.clamp((int) Math.ceil(left / 6.0), 1, 20);
                int ebbColor = left <= 20 ? 0xffff8257 : 0xff80d7ed;
                gui.fill(x - 10, y - 18, x - 10 + bar, y - 17, withAlpha(ebbColor, fade));
            }
        }
        if (tipWindow > 0) {
            int bar = Math.clamp(Math.round(20f * tipWindow / 60f), 1, 20);
            gui.fill(x - 10, y - 25, x - 10 + bar, y - 23, withAlpha(0xffffbf61, fade));
        }
        if (foot > 0) {
            int bar = Math.clamp(Math.round(16f * foot / 20f), 1, 16);
            gui.fill(x - 8, y + 11, x - 8 + bar, y + 13, withAlpha(0xff70f4ec, fade));
        } else if (shield > 0) {
            int bar = Math.clamp(Math.round(16f * shield / 30f), 1, 16);
            gui.fill(x - 8, y + 11, x - 8 + bar, y + 13, withAlpha(0xff81f0e8, fade));
            gui.fill(x + 9, y + 11, x + 11, y + 13, withAlpha(pbCd <= 0 ? 0xffffc16e : 0x99607078, fade));
        } else if (pbCd > 0) {
            int bar = Math.clamp(Math.round(16f * pbCd / 40f), 1, 16);
            gui.fill(x - 8, y + 12, x - 8 + bar, y + 13, withAlpha(0xaa7d9ba6, fade));
        }
        if (queue > 0) {
            int flash = withAlpha((gameTime % 4) < 2 ? 0xffffffff : 0xff70f4ec, fade);
            for (int sx : new int[]{-1, 1}) {
                for (int sy : new int[]{-1, 1}) {
                    int cx = x + sx * 6, cy = y + sy * 6;
                    gui.fill(cx, cy, cx + 1, cy + 1, flash);
                    gui.fill(cx - sx, cy, cx - sx + 1, cy + 1, flash);
                    gui.fill(cx, cy - sy, cx + 1, cy - sy + 1, flash);
                }
            }
        }
        if (hasRetreat) {
            gui.centeredText(font,net.minecraft.network.chat.Component.translatable("hud.myriad.tide.retreat",
                    net.minecraft.network.chat.Component.translatable("hud.myriad.tide."+retreat.name().toLowerCase(java.util.Locale.ROOT))),
                    x,y+28,withAlpha(0xff81f0e8,fade));
        }
        if (!hasHint) return;
        int color=withAlpha(switch(zone) {
            case MISS -> 0xff929fa4;
            case TIP -> 0xff81f0e8;
            case PERFECT -> 0xffffb66e;
            case SHAFT -> 0xffe2a27d;
            default -> 0xfffff8df;
        }, fade);
        var label=net.minecraft.network.chat.Component.translatable("hud.myriad.tide."+zone.name().toLowerCase(java.util.Locale.ROOT));
        if (com.myriad.client.state.ClientPreferences.Option.TIDE_METERS.on())
            label.append(String.format(java.util.Locale.ROOT," %.2f",distance));
        gui.centeredText(font,label,x,y+16,color);
        for (int side : new int[]{-1,1}) {
            for (int i=-4;i<=4;i++) {
                int dx = switch(zone) {
                    case SHAFT -> 9+Math.abs(i);
                    case PERFECT -> 13-Math.abs(i);
                    case TIP -> 12-i*i/8;
                    case MISS -> 12;
                    default -> 11;
                };
                int px=x+side*dx;
                gui.fill(px,y+i,px+1,y+i+1,color);
            }
        }
        if (zone == com.myriad.character.skills.cendu.TideRange.Zone.PERFECT) {
            int gold = withAlpha(0xffffc16e, fade);
            for (int i = 0; i < 80; i++) {
                double a = i * Math.TAU / 80;
                double radius = 14 / (Math.abs(Math.sin(a)) + Math.abs(Math.cos(a)));
                int px = x + (int) Math.round(radius * Math.cos(a));
                int py = y + (int) Math.round(radius * Math.sin(a));
                gui.fill(px, py, px + 1, py + 1, gold);
            }
        }
        if ((full || counter) && zone != com.myriad.character.skills.cendu.TideRange.Zone.MISS) {
            double radius = 16.5;
            for (int i = 0; i < 80; i++) {
                double a = i * Math.TAU / 80;
                int px = x + (int) Math.round(radius * Math.cos(a));
                int py = y + (int) Math.round(radius * Math.sin(a));
                int arcColor;
                if (full && counter) arcColor = ((i / 5) % 2 == 0) ? 0xffffc16e : 0xff6ceadf;
                else if (full) arcColor = i < 40 ? 0xffffc16e : 0xff6ceadf;
                else arcColor = 0xffffc16e;
                gui.fill(px, py, px + 1, py + 1, withAlpha(arcColor, fade));
            }
        }
    }
    private static boolean measureTideSelected() {
        var data = ClientDataHolder.get();
        if (data == null || !"cendu".equals(data.characterId())) return false;
        return com.myriad.character.FirstGroupSkills.resolve(
                CharacterType.CENDU, CharacterType.SLOT_E, data.skillLevels())
                instanceof com.myriad.character.skills.cendu.MeasureTide;
    }

    public static boolean press(Minecraft mc,int slot) {
        if (slot!=CharacterType.SLOT_E || !measureTideSelected()) return false;
        if (owner!=mc.player) {
            owner=mc.player;
            Packets.sendToServer(new TideInputPayload(++sequence,TideInputPayload.Edge.PRESS));
        }
        return true;
    }
    public static boolean end(boolean cancel) {
        var mc=Minecraft.getInstance();
        boolean active=owner!=null && owner==mc.player;
        owner=null;
        if (!active) return false;
        var p=mc.player;
        if (!cancel) p.connection.send(new ServerboundMovePlayerPacket.Rot(p.getYRot(),p.getXRot(),p.onGround(),p.horizontalCollision));
        Packets.sendToServer(new TideInputPayload(sequence,cancel ? TideInputPayload.Edge.CANCEL : TideInputPayload.Edge.RELEASE));
        return true;
    }
    public static void tick(Minecraft mc) {
        if (owner==null) return;
        if (owner!=mc.player || mc.gui.screen()!=null || !measureTideSelected()) end(true);
        else if (!MyriadClient.KEY_SKILL_E.isDown()) end(false);
    }
}
