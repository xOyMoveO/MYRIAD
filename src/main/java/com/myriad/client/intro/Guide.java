package com.myriad.client.intro;

import static com.myriad.game.intro.Exercise.intro;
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
        model.setCustomName(Component.literal(ghost ? intro("demo") : intro("guide_xingli")));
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
            case DRILL -> intro("follow_the_goals_press_esc_for_help");
            case MOVE -> intro("follow_the_stars_to_me");
            case BASIC -> intro("aim_at_the_dummy_and_swing");
            case LEARN -> intro("a_hit_open_the_hub");
            case CAST -> intro("aim_at_the_dummy_and_call_down");
            case HIT -> intro("watch_where_the_bolt_lands");
            case POWER -> intro("buy_one_point_of_strength");
            case BUY -> intro("buy_a_mana_pill_for_your_belt");
            case DRINK -> intro("hold_the_belt_key_select_the_pill");
            case GATHER -> intro("signal_rally_at_the_flag");
            case ARRIVE -> intro("acknowledged_wait_for_your_ally_to_reach");
            case NEAR -> intro("draw_the_bow_and_watch_the_gauge");
            case FAR -> intro("allow_time_for_the_arrow_to_travel");
            case SWEET -> intro("release_when_it_lights_up");
            case TRACK -> intro("aim_a_little_ahead_of_the_moving");
            case HEAL -> intro("aim_at_the_injured_ally_away_from");
            case BLOOM -> intro("target_the_bud_to_make_it_bloom");
            case RESCUE -> intro("turn_to_help_the_ally_in_greater");
            case BACKSTEP -> intro("make_space_before_firing_again");
            case KILL -> intro("keep_your_distance_and_take_the_last");
            case PROTECT -> intro("protect_your_ally_then_strike_together");
            case ULT -> intro("here_he_comes_try_your_ultimate");
            case TOWER -> intro("wait_for_the_tower_to_lock_on");
            case CORE -> intro("one_last_step_destroy_the_crystal");
            case DONE -> intro("you_did_it_welcome_to_myriad");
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
        if (age>=500) return intro("need_help_esc_for_assist_or_skip");
        if (age>=300) return intro("esc_to_watch_a_demo");
        if (age>=200) return switch(previous) {
            case DRINK -> intro("check_mana_cast_first_if_full");
            case CAST,HIT,ULT -> intro("check_range_mana_cooldown_and_sight_lines");
            case GATHER -> intro("aim_at_the_blue_flag_from_within");
            case BLOOM -> intro("target_the_outer_bud_with_an_ally");
            case RESCUE -> intro("face_the_other_ally_with_lower_health");
            default -> intro("approach_the_light_check_distance_and_aim");
        };
        return "";
    }

    static boolean highlight() { return age>=100; }

    static void caption(GuiGraphicsExtractor g,Minecraft mc) {
        if (subtitle<=0 || previous==null) return;
        int cx=g.guiWidth()/2, y=Math.max(58,g.guiHeight()-89);
        String text=intro("xingli")+line(previous);
        int w=Math.min(mc.font.width(text)+18,g.guiWidth()-24);
        g.fill(cx-w/2,y-8,cx+w/2,y+8,0xe0071a34);
        Astral.label(g,Component.literal(text),cx,y,w-8,1,Astral.WHITE);
    }
}
