package com.myriad.client.gui.lobby;

import com.myriad.character.CharacterType;
import net.minecraft.client.model.HumanoidModel;

/** One-shot gestures relative to the sampled combat rig. All channels vanish at both ends. */
final class HeroPerformance {
    private HeroPerformance() {}

    private static float beat(float t, float begin, float peak, float end) {
        return HeroStage.ease(t, begin, peak) * (1 - HeroStage.ease(t, peak, end));
    }

    static void pose(CharacterType hero, HumanoidModel<?> model, float t) {
        float wind = beat(t, 0, .23f, .5f);
        float hold = beat(t, .1f, .48f, 1);
        float cut = beat(t, .28f, .43f, .76f);
        float echo = beat(t, .52f, .69f, .94f);
        float wave = (float) Math.sin(t * Math.PI * 4) * hold;
        var r = model.rightArm;
        var l = model.leftArm;
        switch (hero) {
            case TIANXING -> { r.xRot -= 1.15f * hold; r.yRot += .42f * cut; l.zRot -= .55f * echo; }
            case HANZE -> { r.zRot += .32f * wind; l.xRot -= 1.3f * hold; l.zRot -= .65f * cut; }
            case QINGLUO -> { r.xRot -= .26f * wind; l.xRot -= 1.05f * hold; l.yRot += .52f * echo; }
            case XUANCHEN -> { r.xRot -= .52f * hold; r.yRot += .54f * wave; l.xRot -= .7f * echo; }
            case FENJUE -> { r.xRot -= .82f * wind; r.zRot += .45f * cut; model.head.xRot += .35f * echo; }
            case YINGXIAO -> { r.yRot -= .76f * cut; l.yRot += .76f * echo; r.xRot -= .63f * hold; l.xRot -= .63f * hold; }
            case SULAN -> { r.zRot += .85f * hold; l.zRot -= 1.2f * hold; l.xRot += .35f * wave; }
            case LINGYUAN -> { l.xRot -= 1.8f * hold; l.yRot += .35f * wave; r.zRot += .42f * echo; }
            case CHIXIAO -> { r.zRot += .54f * wind; r.xRot -= .9f * hold; l.xRot -= 1.32f * cut; }
            case YUNSHENG -> { r.xRot -= .65f * hold; r.zRot += .38f * wave; l.xRot -= .92f * echo; }
            case KEHENG -> { r.xRot -= .88f * hold; r.yRot += .75f * (wind - echo); l.zRot -= .74f * hold; }
            case SHUO -> { r.yRot -= .52f * wind; r.xRot -= .86f * cut; model.head.xRot += .36f * hold; }
            case RIVET -> { r.xRot -= .72f * hold; l.yRot += .69f * hold; l.xRot -= .75f * (cut + echo); }
            case LUOXIA -> { r.zRot += .27f * wind; l.xRot -= .43f * hold; r.yRot += .55f * (cut - echo); }
            case CENDU -> { r.xRot -= .45f * hold; r.zRot += .55f * wave; l.zRot -= .68f * cut; }
            case JIE -> { r.yRot += .95f * (wind - cut); r.xRot -= .76f * cut; l.xRot -= 1.2f * echo; }
            case QINUO -> { l.xRot -= 1.45f * hold; l.zRot -= .48f * wave; model.head.yRot += .33f * wave; }
            case YIKE -> { r.xRot -= .32f * wind; l.xRot -= .32f * wind; model.head.xRot += .31f * (cut + echo); }
            case YINZHE -> { r.zRot += .67f * (cut + echo); l.zRot -= .67f * (cut + echo); r.xRot -= .57f * wind; }
            case HUZUO -> { l.xRot -= 1.7f * hold; r.yRot += .47f * wave; l.zRot -= .75f * echo; }
        }
    }
}
