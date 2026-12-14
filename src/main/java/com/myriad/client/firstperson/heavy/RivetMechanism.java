package com.myriad.client.firstperson.heavy;

import com.myriad.client.ClientDataHolder;
import com.myriad.character.skills.rivet.StationArmor;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.platform.HandRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;

import java.util.HashMap;
import java.util.Map;

/** Source coordinates are in pixels. All moving groups share the inventory mesh's pivot. */
final class RivetMechanism {
    private final Map<String, ItemStack> parts = new HashMap<>();
    private double inspectStart = Double.NEGATIVE_INFINITY;
    private boolean sticky;

    void cancel() { inspectStart = Double.NEGATIVE_INFINITY; }

    void inspect(double time) {
        inspectStart = time;
        sticky = Minecraft.getInstance().player.getRandom().nextInt(12) == 0;
    }

    private static float smooth(double t) {
        float u = (float)Math.clamp(t, 0, 1);
        return u*u*(3-2*u);
    }

    private static float pulse(double t, double start, double peak, double end) {
        return smooth((t-start)/(peak-start)) - smooth((t-peak)/(end-peak));
    }

    private void submit(HandRenderContext event, String name, Matrix4f transform, int light) {
        var stack = event.getPoseStack();
        var item = parts.computeIfAbsent(name, key -> {
            var copy = new ItemStack(event.getItemStack().getItem());
            copy.set(DataComponents.ITEM_MODEL, Identifier.parse("myriad:rivet_" + key));
            return copy;
        });
        stack.pushPose();
        try {
            stack.mulPose(transform);
            ClientItemRenderer.submit(Minecraft.getInstance().player, item, ItemDisplayContext.NONE,
                    stack, event.getSubmitNodeCollector(), light);
        } finally { stack.popPose(); }
    }

    static Matrix4f offset(float x, float y, float z) {
        return new Matrix4f().translation(x/16, y/16, z/16);
    }

    float render(HandRenderContext event, double time, double weaponTime, RivetHammerPrototype swing,
                 double impactAge, boolean energized, float skillPressure) {
        double t = time - inspectStart;
        double phase = swing.cut() < 0 ? 10 : (weaponTime-swing.sweepStart())/(swing.sweepEnd()-swing.sweepStart());
        float charge = Math.max(pulse(phase,-.42,.25,.52),pulse(t,15,23,30));
        float strike = impactAge >= 0 ? -pulse(impactAge,0,.45,1.3)*.5f + pulse(impactAge,.55,1.45,4)
                : pulse(phase,.32,.5,.85)*.45f;
        strike += pulse(t,23,28,33);
        float travel = .5f*charge - 1.25f*strike;
        var data = ClientDataHolder.get();
        boolean attack = data != null && data.skillLevels().getOrDefault("rivet_breach_rhythm",0)>0;
        int tier = ClientDataHolder.syncedCounter("g1_rivet_tier");
        float inertiaPressure = tier > 0 ? Math.clamp(ClientDataHolder.syncedCounter("g1_rivet_travel") / 75f, 0f, 1f) : 0f;
        float qChargePressure = Math.clamp(ClientDataHolder.buffTicks("g1_rivet_q_charge") / 100f, 0f, 1f);
        int crushPct = ClientDataHolder.syncedCounter("g1_rivet_shield_crush_pct");
        boolean stored = ClientDataHolder.buffTicks("g1_rivet_shield_crush") > 0;
        float storedPressure = stored ? Math.clamp(crushPct / 100f, 0.15f, 1f) : 0f;
        int armor = ClientDataHolder.syncedCounter(StationArmor.Display.KEY);
        float shieldFraction = StationArmor.Display.decode(armor).percent() / 100f;
        float liveShield = data == null ? 0f : Math.clamp(data.shield() / Math.max(1f, data.maxHealth()), 0f, 1f);
        float pressure = Math.clamp(Math.max(Math.max(inertiaPressure, storedPressure),
                Math.max(Math.max(qChargePressure, skillPressure), Math.max(charge, Math.max(shieldFraction * 0.65f, liveShield)))),
                0f, 1f);
        if (energized && pressure < 0.75f) pressure = 0.75f;
        float test = pulse(t,34,43,55);
        float gauge = sticky && t>=37 && t<41 ? pulse(37,34,43,55) : test;
        int light = event.getPackedLight();
        int glow = 0xf00000 | ((int)(192+48*Math.sin(time*(attack ? .42 : .1))) & 0xf0);
        submit(event,"body",new Matrix4f(),light);
        submit(event,"die",offset(travel,0,0),light);
        submit(event,"drive",offset(-.85f*Math.max(charge,skillPressure)+.55f*strike,0,0),light);
        submit(event,"core",offset(-.35f*charge,0,0),glow);
        submit(event,"guard",offset(0,stored?.65f:attack?0:.45f*pressure,0),light);
        submit(event,"valve",offset(0,.7f*Math.max(pulse(t,29,33,39),pulse(phase,.55,.85,1.35)),0),light);
        submit(event,"needle",offset(-8,14.45f,0).rotateZ(1.05f-2.1f*Math.max(gauge,pressure))
                .translate(.5f,-14.45f/16,0),light);
        for (int i=0;i<3;i++) {
            float vent = Math.max(attack?.65f:0,Math.max(charge,test));
            submit(event,"fin"+i,offset(0,vent*(1.3f-.22f*i),0),light);
            boolean hot = tier > 0 ? i < tier : armor > 0 && test == 0
                    ? shieldFraction * 4 > i + 1 || i == 0 && shieldFraction > 0 && Math.sin(time) > 0
                    : Math.max(pressure,test)*3>i+.3 || attack && Math.sin(time*.42)>.3;
            submit(event,"lamp"+i+(hot?"_hot":""),new Matrix4f(),glow);
        }
        return travel;
    }

    void pose(Matrix4f matrix, double time, boolean left) {
        double t = time-inspectStart;
        float hold = smooth(t/11)-smooth((t-49)/11);
        if (hold<=0) return;
        float roll = smooth((t-10)/9)-smooth((t-40)/10);
        float side = left ? -1 : 1;
        matrix.translate(side*(.715f-.23f*hold),-.46f+.09f*hold,-1.10f-.12f*hold)
                .rotateZ(side*1.32f*hold).rotateY(side*.8f*roll).translate(-side*.715f,.46f,1.10f);
    }
}
