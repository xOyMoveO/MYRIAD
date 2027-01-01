package com.myriad.game.realm.worlds;

import com.myriad.game.realm.Worldbearer;
import com.myriad.game.realm.Worldbearer.Detail;
import com.myriad.game.realm.worlds.RealmScene.Member;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Independent LOD hysteresis per observer. A hidden nearby opponent cannot upgrade a distant view. */
final class WorldbearerView {
    private final Map<UUID,Detail> levels=new HashMap<>();

    void update(Worldbearer model,Map<UUID,Member> members) {
        levels.keySet().retainAll(members.keySet());
        for (var member:members.values()) {
            var probe=model.anchor().add(member.feet().subtract(model.anchor()).scale(40));
            levels.put(member.id(),model.detail(probe,detail(member.id())));
        }
    }

    Detail detail(UUID id) { return levels.getOrDefault(id,Detail.DISTANT); }
    void clear() { levels.clear(); }
}
