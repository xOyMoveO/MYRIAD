package com.myriad.game.realm.worlds;

import com.myriad.game.realm.Worldbearer;
import com.myriad.game.realm.Worldbearer.Detail;
import com.myriad.game.realm.worlds.RealmScene.Member;
import java.util.Collection;
import java.util.List;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import static com.myriad.game.realm.Worldbearer.Detail.*;

/** Read-only WBR-CR-001 scale study. Source centers are pos + size/2, in model units.
 * silhouette.spec.json supplies DISTANT and SEGMENT, distant.spec.json supplies LOCAL.
 * The display is 1:80, with vanilla materials. No display entity supplies collision. */
final class WorldbearerView {
    private record Part(String id, Detail lod, Item item, double x, double y, double z, int w, int h, int d) {}
    private static final List<Part> PARTS = List.of(
            new Part("body", DISTANT, Items.DARK_PRISMARINE, 0, 16.5, 0, 38, 11, 76),
            new Part("neck", DISTANT, Items.DARK_PRISMARINE, 0, 17, -43, 21, 9, 12),
            new Part("skull", DISTANT, Items.DARK_PRISMARINE, 0, 17.5, -56, 25, 13, 16),
            new Part("snout", DISTANT, Items.DARK_PRISMARINE, 0, 14.5, -70, 16, 7, 12),
            new Part("shell", DISTANT, Items.MOSS_BLOCK, 0, 24.5, 0, 40, 5, 76),
            new Part("tail0", DISTANT, Items.DARK_PRISMARINE, 0, 17, 43, 18, 8, 10),
            new Part("tail1", DISTANT, Items.DARK_PRISMARINE, 0, 14.5, 53, 15, 7, 10),
            new Part("tail2", DISTANT, Items.DARK_PRISMARINE, 0, 12, 63, 12, 6, 10),
            new Part("tail3", DISTANT, Items.DARK_PRISMARINE, 0, 9.5, 73, 9, 5, 10),
            new Part("tail4", DISTANT, Items.DARK_PRISMARINE, 0, 7, 83, 6, 4, 10),
            new Part("lfore", DISTANT, Items.DARK_PRISMARINE, -16, 10, -24, 11, 14, 12),
            new Part("rfore", DISTANT, Items.DARK_PRISMARINE, 16, 10, -24, 11, 14, 12),
            new Part("lhind", DISTANT, Items.DARK_PRISMARINE, -16, 10, 24, 11, 14, 12),
            new Part("rhind", DISTANT, Items.DARK_PRISMARINE, 16, 10, 24, 11, 14, 12),
            new Part("lhorn", DISTANT, Items.QUARTZ_BLOCK, -9, 30, -54, 4, 12, 4),
            new Part("rhorn", DISTANT, Items.QUARTZ_BLOCK, 9, 30, -54, 4, 12, 4),
            new Part("lake", SEGMENT, Items.LAPIS_BLOCK, 0, 29.5, 0, 15, 1, 20),
            new Part("garden", SEGMENT, Items.MOSS_BLOCK, 0, 28, 0, 34, 2, 66),
            new Part("girdle", SEGMENT, Items.GOLD_BLOCK, 0, 21.5, 0, 42, 2, 78),
            new Part("tower0", SEGMENT, Items.GOLD_BLOCK, 0, 31, 18, 8, 4, 8),
            new Part("tower1", SEGMENT, Items.GOLD_BLOCK, 0, 36, 18, 6, 4, 6),
            new Part("tower2", SEGMENT, Items.GOLD_BLOCK, 0, 41, 18, 4, 4, 4),
            new Part("lforefoot", SEGMENT, Items.DARK_PRISMARINE, -16, 2, -25, 14, 4, 16),
            new Part("rforefoot", SEGMENT, Items.DARK_PRISMARINE, 16, 2, -25, 14, 4, 16),
            new Part("lhindfoot", SEGMENT, Items.DARK_PRISMARINE, -16, 2, 23, 14, 4, 16),
            new Part("rhindfoot", SEGMENT, Items.DARK_PRISMARINE, 16, 2, 23, 14, 4, 16),
            new Part("jaw", SEGMENT, Items.DARK_PRISMARINE, 0, 9.5, -67, 13, 3, 16),
            new Part("fin", SEGMENT, Items.LAPIS_BLOCK, 0, 9, 88, 5, 10, 7),
            new Part("leye0", LOCAL, Items.GOLD_BLOCK, -5, 19, -64.5, 2, 2, 1),
            new Part("leye1", LOCAL, Items.GOLD_BLOCK, -8, 20, -64.5, 2, 2, 1),
            new Part("leye2", LOCAL, Items.GOLD_BLOCK, -11, 21, -64.5, 2, 2, 1),
            new Part("reye0", LOCAL, Items.GOLD_BLOCK, 5, 19, -64.5, 2, 2, 1),
            new Part("reye1", LOCAL, Items.GOLD_BLOCK, 8, 20, -64.5, 2, 2, 1),
            new Part("reye2", LOCAL, Items.GOLD_BLOCK, 11, 21, -64.5, 2, 2, 1),
            new Part("lwhisker", LOCAL, Items.QUARTZ_BLOCK, -19, 10.5, -64, 1, 1, 13),
            new Part("rwhisker", LOCAL, Items.QUARTZ_BLOCK, 19, 10.5, -64, 1, 1, 13),
            new Part("lbeard", LOCAL, Items.QUARTZ_BLOCK, -13, 11, -59, 2, 2, 21),
            new Part("rbeard", LOCAL, Items.QUARTZ_BLOCK, 13, 11, -59, 2, 2, 21),
            new Part("lforepeak", LOCAL, Items.DARK_PRISMARINE, -11, 31, -24, 9, 4, 10),
            new Part("rforepeak", LOCAL, Items.DARK_PRISMARINE, 11, 31, -24, 9, 4, 10));
    private Detail detail = DISTANT;

    void render(Worldbearer model, CarrierDeck deck, Collection<Member> viewers,
                long tick, boolean lowered, long rekindled) {
        // One shared visible silhouette, refined for the nearest observer, using the
        // 40:1 contact volume (six blocks to the stable city, 240 at world scale).
        Detail next = DISTANT;
        for (var member : viewers) {
            var offset = member.feet().subtract(model.anchor());
            var observed = model.detail(model.anchor().add(offset.scale(40)), detail);
            if (observed.ordinal() > next.ordinal()) next = observed;
        }
        for (var part : PARTS) {
            if (part.lod.ordinal() > next.ordinal()) {
                if (part.lod.ordinal() <= detail.ordinal()) deck.remove(part.id);
                continue;
            }
            boolean eye = part.id.contains("eye");
            int order = eye ? part.id.charAt(4)-'0' + (part.id.startsWith("l") ? 0 : 3) : 0;
            var item = eye && rekindled>=0 && tick-rekindled>=order*8L ? Items.SEA_LANTERN : part.item;
            double nod = lowered && part.z < -48 ? -.62 : 0;
            double step = part.y < 11 && part.z > -40 && part.z < 40
                    ? .22 * Math.max(0, Math.sin(tick * .043) * Math.signum(part.z * part.x)) : 0;
            var center = model.anchor().add(part.x/10, 10 + part.y/10 + nod + step, part.z/10);
            deck.mark(part.id, center, item, part.w/10f, part.h/10f, part.d/10f);
        }
        detail = next;
    }

    Detail detail() { return detail; }
}
