package com.myriad.character.skills.sulan;

import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.network.payload.AbilityVfxPayload;

/** Pose and feather-detachment signals for Sulan's first-person and observer third-person animations. */
public final class WindCastAnimation {
    public static final int CAST=320, WINDUP=321, CANCEL=322, DASH_START=323, DASH_HOLD=324, DASH_STOP=325,
            BASIC_CONTACT=326, BOOMERANG_HOLD=327, BOOMERANG_CATCH=328, BOOMERANG_DISSIPATE=329, BASIC_SWING=330;
    public static final int RELEASE_LIFE=15, REFRESH_LIFE=7;

    private WindCastAnimation(){}

    public static boolean cue(AbilityVfxPayload p){
        if(p.theme()!=4||p.kind()!=AbilityVfxGeometry.CHARGE||p.angle()!=(int)p.angle())return false;
        int signal=(int)p.angle();
        if(signal==BASIC_SWING)return p.variant()>=0&&p.variant()<=2;
        return p.variant()>=2&&signal>=CAST&&signal<=BOOMERANG_DISSIPATE&&signal!=BASIC_CONTACT;
    }

    public static boolean basicContact(AbilityVfxPayload p){
        return p.theme()==4&&p.personal()&&p.kind()==AbilityVfxGeometry.BURST
                &&p.variant()==0&&p.angle()==BASIC_CONTACT;
    }

    public static boolean inMotion(int cue){
        return cue==DASH_START||cue==DASH_HOLD;
    }
}
