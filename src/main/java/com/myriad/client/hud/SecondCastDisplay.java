package com.myriad.client.hud;

import com.myriad.client.ClientDataHolder;
/** 二段技能 HUD 约定：服务器同步 <技能ID>_recast，技能图标上方便自动显示剩余窗口。 */
public final class SecondCastDisplay {
    private SecondCastDisplay() { }

    public static int remainingTicks(String skillId) {
        return ClientDataHolder.buffTicks(skillId + "_recast");
    }
}
