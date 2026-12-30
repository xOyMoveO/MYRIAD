package com.myriad.client.firstperson.dagger;

import com.myriad.client.gui.lobby.HeroStage;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.firstperson.dagger.CenduMotion.Frame;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** The shaft follows both posed palms, including vanilla's slim-arm offsets. */
public final class CenduHeldView {
    private CenduHeldView() {}

    private static AbstractClientPlayer actor(ArmedEntityRenderState s) {
        var mc=Minecraft.getInstance();
        if (!(s instanceof AvatarRenderState a) || a.isSpectator || a.isInvisible || mc.level==null
                || !ClientDataHolder.modEnabled() || !s.getMainHandItemStack().is(ModItems.LIANGCHAO_SPEAR.get())
                || !(HeroStage.actor(a) instanceof AbstractClientPlayer p) || !p.isAlive()
                || p!=mc.player && !HeroStage.isPreview(a) && !FogOfWarClient.shouldRenderPlayer(a.id)) return null;
        return p;
    }

    private static Frame sample(AbstractClientPlayer p,ArmedEntityRenderState s) {
        return CenduMotion.frame(p,s.ageInTicks-(float)Math.floor(s.ageInTicks));
    }

    public static void pose(HumanoidModel<?> model, HumanoidRenderState s) {
        var p=actor(s);
        if (p==null) return;
        var f=sample(p,s);
        pose(model,s,f,p.getOffhandItem().isEmpty());
    }

    static void pose(HumanoidModel<?> model, HumanoidRenderState s, Frame f, boolean support) {
        int side=s.mainArm==HumanoidArm.RIGHT ? 1 : -1;
        var rear=side==1 ? model.rightArm : model.leftArm;
        var front=side==1 ? model.leftArm : model.rightArm;
        float push=f.push(), w=f.weight();
        float sway=(float)Math.sin(f.clock()*.62)*f.speed();
        float twist=switch(f.cue()) {
            case SIDE -> -.68f*w;
            case TURN,SWEEP -> (float)Math.cos(f.age()*.36)*w*1.4f;
            case KILL,PICK -> (float)Math.sin(f.age()*.28)*w;
            default -> 0;
        };
        float wide=switch(f.cue()) {
            case SHORT,BRACE,RECOIL,WATCH,PICK,SWEEP -> w;
            default -> 0;
        };
        float up=switch(f.cue()) {
            case PLANT,WIN -> w;
            case LIFT -> .44f*w;
            default -> 0;
        };
        float step=switch(f.cue()) {
            case HEAVY -> .48f*w;
            case RETREAT -> -.4f*w;
            case RUSH -> .5f*w-.35f*f.stop();
            default -> .19f*push;
        };
        model.body.yRot+=side*(.22f+.36f*push+twist*.52f);
        model.body.xRot+=step+.12f*f.speed()-.14f*f.retreat();
        model.leftLeg.xRot+=side*step;
        model.rightLeg.xRot-=side*step;
        rear.xRot=-.38f-.60f*push-.58f*wide+.23f*up+.09f*sway+.26f*f.retreat();
        rear.yRot=side*(.28f+twist-.23f*wide);
        rear.zRot=side*(.12f-.28f*wide);
        if (support) {
            front.xRot=-1.25f-.26f*push-.25f*wide-1.26f*up-.10f*f.speed()+.08f*sway;
            front.yRot=side*(1.03f-.91f*wide+twist*.46f+.09f*up);
            front.zRot=side*(.16f+.38f*up);
            if (f.cue()==CenduMotion.Cue.PLANT || f.cue()==CenduMotion.Cue.WIN) {
                rear.xRot+=(-.96f-rear.xRot)*w;
                front.xRot+=(-2.18f-front.xRot)*w;
                rear.yRot+=(-.82f*side-rear.yRot)*w;
                front.yRot+=(.82f*side-front.yRot)*w;
                rear.zRot*=1-w;
                front.zRot*=1-w;
            }
        }
    }

    public static Matrix4f grip(Vector3f rear, Vector3f front, boolean left, float slide) {
        var axis=new Vector3f(front).sub(rear).normalize();
        var rot=new Quaternionf().rotationTo(new Vector3f(0,1,0),axis);
        if (left) rot.rotateY((float)Math.PI);
        return new Matrix4f().translation(rear).rotate(rot).scale(.94f).translate(0,.29f-slide,0);
    }

    public static Vector3f palm(PlayerModel model,AvatarRenderState s,HumanoidArm arm) {
        var stack=new PoseStack();
        model.translateToHand(s,arm,stack);
        return stack.last().pose().transformPosition(new Vector3f(arm==HumanoidArm.RIGHT ? -.0625f:.0625f,.55f,0));
    }

    public static boolean submit(Object parent, ArmedEntityRenderState s, ItemStack item, HumanoidArm arm,
                                 PoseStack stack, SubmitNodeCollector out, int light) {
        if (!(parent instanceof PlayerModel model) || arm!=s.mainArm || !item.is(ModItems.LIANGCHAO_SPEAR.get())) return false;
        var p=actor(s);
        if (p==null) return false;
        var a=(AvatarRenderState)s;
        var f=sample(p,s);
        boolean left=arm==HumanoidArm.LEFT;
        var rear=palm(model,a,arm);
        var front=palm(model,a,arm.getOpposite());
        if (!p.getOffhandItem().isEmpty() || rear.distanceSquared(front)<.01f)
            front.set(rear).add(left?-.15f:.15f,-.2f,-.65f);
        float slide=switch(f.cue()) {
            case SHORT -> .24f*f.weight();
            case PLANT,WIN -> .27f*f.weight();
            default -> -.07f*f.push();
        };
        var itemPose=grip(rear,front,left,slide);
        var mc=Minecraft.getInstance();
        double distance=mc.player==null ? 0 : mc.player.distanceTo(p);
        CenduDetails.submit(p,item,stack,out,light,itemPose,f,false,distance);
        if (distance>32 || !com.myriad.client.state.ClientPreferences.Option.CENDU_COSMETICS.on()) return true;
        var kit=new Kit(p,stack,out,light);
        float cape=(float)(.08+.63*f.speed()+.19*f.stop()+.12*f.push()+.045*Math.sin(f.clock()*.19));
        float knot=(float)(.19*Math.sin(f.clock()*.37)+.52*f.turn()+.32*f.lateral());
        kit.part(model.body,"belt",0,0,0,0,0,1);
        kit.part(model.body,"cloak",0,0,2.6f,cape,0,1);
        kit.part(model.body,"cord",2,10,-3,-.16f-f.speed()*.42f,knot,1);
        boolean slim=p.getSkin().model()==PlayerModelType.SLIM;
        float offset=slim?.5f:1;
        kit.part(model.leftArm,"arm",offset,0,0,0,0,slim?.81f:1);
        kit.part(model.rightArm,"arm",-offset,0,0,0,0,slim?.81f:1);
        kit.part(model.leftLeg,"skirt",.12f,0,0,-.05f,.04f,1);
        kit.part(model.rightLeg,"skirt",-.12f,0,0,-.05f,-.04f,1);
        return true;
    }

    private record Kit(AbstractClientPlayer p,PoseStack stack,SubmitNodeCollector out,int light) {
        void part(ModelPart bone,String name,float x,float y,float z,float pitch,float roll,float width) {
            var mesh=ModItems.LIANGCHAO_SPEAR.get().getDefaultInstance();
            mesh.set(DataComponents.ITEM_MODEL,Identifier.fromNamespaceAndPath("myriad","cendu_mantle_"+name));
            stack.pushPose();
            try {
                bone.translateAndRotate(stack);
                stack.translate(x/16,y/16,z/16);
                stack.mulPose(new Matrix4f().rotateZ(roll).rotateX(pitch).scale(width,-1,-1));
                ClientItemRenderer.submit(p,mesh,ItemDisplayContext.NONE,stack,out,light);
            } finally {
                stack.popPose();
            }
        }
    }
}
