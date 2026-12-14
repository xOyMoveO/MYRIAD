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
    public static boolean rushing() {
        var mc=Minecraft.getInstance();
        return mc.player!=null && mc.player==rushing && mc.level.getGameTime()<rushUntil;
    }

    public static void rush(long start) {
        rushing = Minecraft.getInstance().player;
        rushUntil = start + 6;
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
    public static void draw(net.minecraft.client.gui.GuiGraphicsExtractor gui,net.minecraft.client.gui.Font font) {
        var mc=Minecraft.getInstance();
        if (viewer!=mc.player || mc.player==null || !mc.player.isAlive()
                || !"cendu".equals(ClientDataHolder.characterId())
                || !mc.player.getMainHandItem().is(com.myriad.registry.ModItems.LIANGCHAO_SPEAR.get())) return;
        long remaining = rushUntil - mc.level.getGameTime();
        if (com.myriad.client.state.ClientPreferences.Option.TIDE_AIR.on() && rushing == mc.player && remaining > 0 && remaining <= 6) {
            int alpha = (int)(remaining * 11 * com.myriad.client.state.ClientPreferences.Option.VIGNETTE.value()/100);
            int depth = gui.guiHeight()/6;
            gui.fillGradient(0,0,gui.guiWidth(),depth,alpha<<24 | 0x06494e,0x0006494e);
            gui.fillGradient(0,gui.guiHeight()-depth,gui.guiWidth(),gui.guiHeight(),0x0050efde,alpha<<24 | 0x50efde);
        }
        if (!RANGE.on()) return;
        if (retreat != null && mc.level.getGameTime() < retreatUntil
                && com.myriad.client.state.ClientPreferences.Option.TIDE_PREVIEW.on()) {
            gui.centeredText(font,net.minecraft.network.chat.Component.translatable("hud.myriad.tide.retreat",
                    net.minecraft.network.chat.Component.translatable("hud.myriad.tide."+retreat.name().toLowerCase(java.util.Locale.ROOT))),
                    gui.guiWidth()/2,gui.guiHeight()/2+28,0xff81f0e8);
        }
        if (mc.level.getGameTime()>=expires || zone==null || distance<=0) return;
        int color=switch(zone) {
            case MISS -> 0xff929fa4;
            case TIP -> 0xff81f0e8;
            case PERFECT -> 0xffffb66e;
            case SHAFT -> 0xffe2a27d;
            default -> 0xfffff8df;
        };
        int x=gui.guiWidth()/2, y=gui.guiHeight()/2;
        var label=net.minecraft.network.chat.Component.translatable("hud.myriad.tide."+zone.name().toLowerCase(java.util.Locale.ROOT));
        if (com.myriad.client.state.ClientPreferences.Option.TIDE_METERS.on())
            label.append(String.format(java.util.Locale.ROOT," %.2f",distance));
        gui.centeredText(font,label,x,y+16,color);
        boolean full=ClientDataHolder.syncedCounter("g1_cendu_crest")>=3;
        boolean counter=ClientDataHolder.buffTicks("g1_cendu_tip_window")>0;
        for (int side : new int[]{-1,1}) {
            for (int i=-4;i<=4;i++) {
                int dx = switch(zone) {
                    case SHAFT -> 9+Math.abs(i);
                    case PERFECT -> 13-Math.abs(i);
                    case TIP -> 12-i*i/8;
                    default -> 11;
                };
                int px=x+side*dx;
                gui.fill(px,y+i,px+1,y+i+1,color);
            }
        }
        if (full || counter || zone==com.myriad.character.skills.cendu.TideRange.Zone.PERFECT) {
            for(int i=0;i<80;i++) {
                double a=i*Math.TAU/80;
                double radius=zone==com.myriad.character.skills.cendu.TideRange.Zone.PERFECT ?
                        14/(Math.abs(Math.sin(a))+Math.abs(Math.cos(a))) : 15;
                int px=x+(int)Math.round(radius*Math.cos(a)),py=y+(int)Math.round(radius*Math.sin(a));
                gui.fill(px,py,px+1,py+1,i<40 || !full ? 0xffffc16e : 0xff6ceadf);
            }
        }
        int stacks=ClientDataHolder.syncedCounter("g1_cendu_crest");
        int left=ClientDataHolder.buffTicks("g1_cendu_crest_time");
        if (stacks>0) {
            for (int i=0;i<3;i++) {
                int px=x-10+i*7;
                gui.fill(px,y-21,px+6,y-19,i<stacks ? (full?0xffffc16e:0xff66e8de) : 0x77406569);
            }
            gui.fill(x-10,y-18,x-10+Math.clamp(left/6,0,20),y-17,0xff80d7ed);
        }
    }
    public static boolean press(Minecraft mc,int slot) {
        if (slot!=CharacterType.SLOT_Q || !"cendu".equals(ClientDataHolder.characterId())) return false;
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
        if (owner!=mc.player || mc.gui.screen()!=null || !"cendu".equals(ClientDataHolder.characterId())) end(true);
        else if (!MyriadClient.KEY_SKILL_Q.isDown()) end(false);
    }
}
