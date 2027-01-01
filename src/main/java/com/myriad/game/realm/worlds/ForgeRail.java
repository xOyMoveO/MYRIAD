package com.myriad.game.realm.worlds;

import com.myriad.game.arena.MatchTempo;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.lane.LaneSystem.Kind;
import com.myriad.game.realm.worlds.RealmScene.Site;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/** The isolated factory projects a supply-neutral wave. It never spawns a second lane army. */
public final class ForgeRail {
    private ForgeRail() {}

    public record Wave(List<Kind> middle, List<Kind> branch, int side) {}

    public static Wave route(List<Kind> roster, int wave, boolean dual, int next) {
        if (wave < 1 || Math.abs(next) > 1) throw new IllegalArgumentException();
        boolean split = dual ? wave >= 3 && wave % 2 == 1 : wave % 3 == 0;
        int side = !split ? 0 : next != 0 && dual ? next : !dual || wave % 4 == 3 ? -1 : 1;
        var middle = new ArrayList<Kind>();
        var branch = new ArrayList<Kind>();
        for (Kind kind : roster) {
            if (split && kind == Kind.MELEE && branch.size() < 2) branch.add(kind);
            else middle.add(kind);
        }
        return new Wave(List.copyOf(middle), List.copyOf(branch), side);
    }

    /** Endpoints are shared. The garden bend turns in two stages before the bridge. */
    static Vec3 point(Site site, double x, int side) {
        double distance = Math.min(6, Math.abs(x));
        double z = site.cherry() ? Math.min(4, (6 - distance) * 1.4) + Math.max(0, 1 - distance / 2)
                : Math.min(4, (6 - distance) * 2);
        return site.center().add(x, 0, side * z);
    }

    static final class Parade {
        private long last;
        private long launched = -1;
        private Wave wave;
        private int batch;
        private int next;

        void divert(int side) { next = side; }

        void update(Site site, CarrierDeck deck, long tick, int west, int east) {
            MatchTempo tempo = site.cherry() ? MatchTempo.CHERRY_V3 : MatchTempo.CLOUDFORGE_V1;
            long first = Math.floorMod(tempo.firstWaveTicks() - 4200, tempo.waveIntervalTicks());
            if (tick < first) return;
            long number = (tick - first) / tempo.waveIntervalTicks() + 1;
            if (number > last) {
                last = number;
                launched = first + (number - 1) * tempo.waveIntervalTicks();
                List<Kind> roster = new ArrayList<>();
                for (int i = 0; i < LaneSystem.MELEE_PER_WAVE; i++) roster.add(Kind.MELEE);
                for (int i = 0; i < LaneSystem.RANGED_PER_WAVE; i++) roster.add(Kind.RANGED);
                wave = route(roster, (int)number, launched >= 5400, next);
                if (wave.side != 0 && launched >= 5400) next = 0;
                batch = west | east << 2;
            }
            if (tick % 6 != 0) return;
            for (int side : new int[]{-1, 1}) {
                int production = (side < 0 ? batch : batch >> 2) & 3;
                int duration = production == 3 ? 150 : 210;
                for (int i = 0; i < wave.middle.size() + wave.branch.size(); i++) {
                    String id = "wave" + side + "." + i;
                    double progress = (tick - launched - i * 12d) / duration;
                    if (progress < 0 || progress > 1) {
                        deck.remove(id);
                        continue;
                    }
                    int branch = i < wave.middle.size() ? 0 : wave.side;
                    var pos = point(site, side * (6 - 12 * progress), branch).add(0, .37, side * .48);
                    deck.mark(id, pos, side < 0 ? Items.LAPIS_BLOCK : Items.REDSTONE_BLOCK, .48f, .68f);
                }
            }
        }
    }
}
