package com.myriad.client.intro;

import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.astral.UiSounds;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.game.intro.Course.Step;
import com.myriad.game.intro.Trial;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.Rotations;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import static com.myriad.game.intro.Course.Step.*;

/** Render-only proxies. Never register with combat, collision or server targeting. */
final class Guide {
    private static ClientLevel world;
    private static ArmorStand mentor;
    private static SimpleSoundInstance voice;
    private static Step previous;
    private static int age, subtitle, transform;
    private static boolean intro, result, spirit;

    static ArmorStand proxy(ClientLevel level, boolean ghost) {
        var model = new ArmorStand(level,0,0,0);
        int id=-1024;
        while (level.getEntity(id)!=null) id--;
        model.setId(id);
        model.setNoGravity(true);
        model.setShowArms(true);
        model.setNoBasePlate(true);
        model.getEntityData().set(ArmorStand.DATA_CLIENT_FLAGS,(byte)(model.getEntityData().get(ArmorStand.DATA_CLIENT_FLAGS)
                | ArmorStand.CLIENT_FLAG_MARKER));
        model.setItemSlot(EquipmentSlot.HEAD,new ItemStack(ghost ? Items.IRON_HELMET : Items.DIAMOND_HELMET));
        model.setItemSlot(EquipmentSlot.CHEST,new ItemStack(Items.IRON_CHESTPLATE));
        model.setItemSlot(EquipmentSlot.LEGS,new ItemStack(Items.DIAMOND_LEGGINGS));
        model.setItemSlot(EquipmentSlot.FEET,new ItemStack(Items.GOLDEN_BOOTS));
        model.setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(ghost ? Items.IRON_SWORD : Items.NETHER_STAR));
        model.setCustomName(Component.literal(ghost ? "操作示范" : "引星者 · 星璃"));
        model.setCustomNameVisible(ghost);
        level.addEntity(model);
        return model;
    }

    static void clear(Minecraft mc) {
        if (mentor!=null) mentor.discard();
        if (voice!=null) mc.getSoundManager().stop(voice);
        world=null;
        mentor=null;
        voice=null;
        previous=null;
        intro=result=spirit=false;
        age=subtitle=transform=0;
    }

    static void tick(Minecraft mc) {
        var view=Trial.view();
        if (!Trial.active(mc.getSingleplayerServer()) || mc.level==null || mc.player==null || view==null) {
            if (world!=null) clear(mc);
            return;
        }
        if (world!=mc.level) { clear(mc); world=mc.level; }
        if (mc.gui.screen()!=null || mc.isPaused()) return;
        if (!intro) {
            intro=true;
            if (view.step()==MOVE && Astral.motion() && !view.repeat()) {
                mentor=proxy(world,false);
                mentor.snapTo(-1.5,128,5.5,180,0);
                mentor.setYBodyRot(180);
                mc.gui.setScreen(new Flyover());
                return;
            }
        }
        if (view.step()!=previous) {
            age=0;
            previous=view.step();
            if (previous!=DONE) result=false;
            replay();
        }
        age++;
        if (subtitle>0) subtitle--;
        boolean flying = previous!=MOVE && previous!=DONE;
        if (spirit!=flying) { spirit=flying; transform=Astral.motion()?24:0; }
        if (transform>0) transform--;
        boolean human=transform>12 ? flying : !flying;
        var pos=mc.player.position();
        if (human) {
            if (mentor==null) mentor=proxy(world,false);
            var at=previous==DONE ? pos.add(-2,0,2) : new Vec3(-1.5,128,5.5);
            mentor.snapTo(at,180,0);
            mentor.setYBodyRot(180);
            mentor.setRightArmPose(new Rotations(-70,0,(float)(18+Math.sin(age*.18)*12)));
        } else if (mentor!=null) { mentor.discard(); mentor=null; }
        if (age%3==0) {
            boolean detailed=Astral.motion() && Option.UI_QUALITY.value()>0;
            var star=human ? mentor.position().add(0,2.2,0)
                    : pos.add(mc.player.getLookAngle().multiply(1,0,1).scale(2)).add(-1.4,1.6,0);
            if (detailed) ring(star,transform>0?.5:.19,4);
            if (previous==DONE && detailed && age<100) ring(pos.add(0,.3,0),age*.04,14);
            if (previous!=DONE && previous!=DRILL) {
                double end=destination(previous);
                double dz=end-pos.z;
                for (int i=2;i<Math.min(Math.abs(dz),16);i+=detailed?2:4) {
                    double x=pos.x+(.5-pos.x)*Math.min(1,i/Math.max(1,Math.abs(dz)));
                    world.addParticle(ParticleTypes.END_ROD,x,128.1,pos.z+Math.copySign(i,dz),0,0,0);
                }
                ring(new Vec3(.5,128.08,end),1,6);
            }
        }
        if (!result && previous==DONE && age>=(!Astral.motion() || view.repeat()?12:100)) {
            result=true;
            mc.gui.setScreen(new TrialScreen(null,TrialScreen.Page.RESULT));
        }
    }

    private static void ring(Vec3 center,double radius,int count) {
        for(int i=0;i<count;i++) {
            double angle=i*Math.PI*2/count+age*.045;
            world.addParticle(ParticleTypes.END_ROD,center.x+Math.cos(angle)*radius,center.y,
                    center.z+Math.sin(angle)*radius,0,0,0);
        }
    }

    static double destination(Step step) {
        return switch(step) {
            case GATHER,ARRIVE -> 24;
            case ULT,BACKSTEP,KILL,PROTECT -> 32;
            case TOWER -> 51;
            case CORE,DONE -> 68;
            default -> 10;
        };
    }

    static int milestone(Step step) {
        return switch(step) {
            case MOVE -> 1;
            case BASIC,NEAR,HEAL -> 2;
            case FAR,SWEET,BLOOM -> 3;
            case TRACK,RESCUE -> 4;
            case LEARN,CAST,HIT -> 3;
            case POWER,BUY,DRINK -> 4;
            case GATHER,ARRIVE -> 5;
            case DONE -> 7;
            default -> 6;
        };
    }

    private static String line(Step step) {
        return switch(step) {
            case DRILL -> "按目标逐项练习，需要帮助时按 Esc。";
            case MOVE -> "沿着星光，来我这边。";
            case BASIC -> "对准人偶，试着挥一剑。";
            case LEARN -> "打中了！现在打开界枢。";
            case CAST -> "瞄准人偶，让雷电落下。";
            case HIT -> "看清落点，等电弧命中。";
            case POWER -> "选中力量，买一点试试。";
            case BUY -> "买一枚回灵丹，放进战术腰带。";
            case DRINK -> "按住腰带键，选中回灵丹再松开。";
            case GATHER -> "朝旗帜发出集合信号，叫队友过来。";
            case ARRIVE -> "收到回应了，等他走到旗边。";
            case NEAR -> "拉开弓，留意刻度。";
            case FAR -> "给箭留足飞行距离。";
            case SWEET -> "亮起来的时候松弦！";
            case TRACK -> "看准它前进的方向，稍微往前瞄。";
            case HEAL -> "看准少血的队友，别点到花苞。";
            case BLOOM -> "留意阵边的花心，点苞让它绽放。";
            case RESCUE -> "另一位队友更危险，转身救援。";
            case BACKSTEP -> "拉开距离，再找机会射击。";
            case KILL -> "保持距离，最后一箭交给你。";
            case PROTECT -> "护住队友，再一起反击。";
            case ULT -> "他来了。现在试试九天神雷！";
            case TOWER -> "等塔锁定小兵，再出手。";
            case CORE -> "最后一步，击破水晶！";
            case DONE -> "做到了！欢迎你，正式踏入万象。";
        };
    }

    static boolean speaking() {
        return voice!=null && Minecraft.getInstance().getSoundManager().isActive(voice);
    }

    static void replay() {
        if (previous==null) return;
        subtitle=90;
        var sounds=Minecraft.getInstance().getSoundManager();
        if (voice!=null) sounds.stop(voice);
        var id=Identifier.parse("myriad:intro/xingli/"+previous.name().toLowerCase(java.util.Locale.ROOT));
        if (sounds.getSoundEvent(id)!=null && Option.HERO_VOLUME.on()) {
            voice=SimpleSoundInstance.forUI(SoundEvent.createVariableRangeEvent(id),1,Option.HERO_VOLUME.value()/100f);
            sounds.play(voice);
        } else if (Option.UI_VOLUME.on()) {
            if (previous==DONE) UiSounds.crystal.run();
            else UiSounds.confirm.run();
        }
    }

    static String help() {
        if (previous==null || previous==DONE || previous==DRILL) return "";
        if (age>=500) return "遇到困难？Esc 可选择减压或跳步";
        if (age>=300) return "Esc 可观看操作示范";
        if (age>=200) return switch(previous) {
            case DRINK -> "检查法力，满蓝时先施法";
            case CAST,HIT,ULT -> "检查射程、法力与冷却，移开障碍";
            case GATHER -> "走到距青旗 18 格以内，对准旗面";
            case BLOOM -> "点选阵边花苞，确保队友在附近";
            case RESCUE -> "面向另一侧血量更低的队友";
            default -> "靠近地面光点，检查目标和距离";
        };
        return "";
    }

    static boolean highlight() { return age>=100; }

    static void caption(GuiGraphicsExtractor g,Minecraft mc) {
        if (subtitle<=0 || previous==null) return;
        int cx=g.guiWidth()/2, y=Math.max(58,g.guiHeight()-89);
        String text="✦ 星璃   "+line(previous);
        int w=Math.min(mc.font.width(text)+18,g.guiWidth()-24);
        g.fill(cx-w/2,y-8,cx+w/2,y+8,0xe0071a34);
        Astral.label(g,Component.literal(text),cx,y,w-8,1,Astral.WHITE);
    }
}
