package com.myriad.client.gui.lobby;

import com.google.gson.JsonParser;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.client.ClientAssertions;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import static com.myriad.client.gui.lobby.HeroArchiveScreen.Status.*;

/** Runs before joining a world. Never writes a plan or sends a learning request. */
public final class ArchiveDiagramChecks {
    /** This assertion needs actual translated resources. CLIENT_STARTED can precede language application. */
    public static void verifyTwinText() {
        var q = HeroArchiveScreen.costs(FirstGroupSkills.node("huzuo", 2), 1);
        var zuo = q.getFirst().text().getString();
        var wei = q.getLast().text().getString();
        if (!zuo.contains("35") || !zuo.contains("8") || !wei.contains("40") || !wei.contains("9"))
            throw new AssertionError("Translated Q costs: " + zuo + " / " + wei);
    }

    public static void verify(ClientAssertions h) {
        var font = Minecraft.getInstance().font;
        h.assertTrue(SkillDiagram.layoutText(font, 160, "a||b") == null, "Incomplete route should be hidden");
        h.assertTrue(SkillDiagram.layoutText(font, 160, "") == null, "Missing route should be hidden");
        for (String locale : List.of("zh_cn", "en_us")) {
            String file = "/assets/myriad/lang/" + locale + ".json";
            try (var reader = new InputStreamReader(Objects.requireNonNull(
                    ArchiveDiagramChecks.class.getResourceAsStream(file)), StandardCharsets.UTF_8)) {
                var entries = JsonParser.parseReader(reader).getAsJsonObject();
                for (var role : CharacterType.playableValues()) {
                    var info=HeroCatalog.of(role);
                    h.assertTrue(info!=null && info.aliases().contains(HeroCatalog.normalize(entries.get(role.nameKey()).getAsString()))
                            && info.aliases().contains(role.getId()),"Cross-language hero aliases "+role);
                    h.assertTrue(entries.has("myriad.archive.entry."+role.getId()) && entries.has("myriad.archive.timing."+role.getId())
                            && entries.has("hero.guide."+role.getId()),"All three guide layers "+role);
                    for(int axis=0;axis<6;axis++)h.assertTrue(info.band(axis)>=1 && info.band(axis)<=3
                            && FirstGroupSkills.node(role.getId(),info.source(axis))!=null,"Six sourced axes "+role);
                    for (var a : FirstGroupSkills.candidates(role.getId())) {
                        if(locale.equals("zh_cn"))for(int level=1;level<=20;level++){
                            int ceiling=SkillComparison.ceiling(a,level);
                            h.assertTrue(ceiling==(a.isPassive()?FirstGroupSkills.passiveRank(level)
                                    :Math.min(a.maxRank(),a.isUltimate()?level/4:level)),"Preview gate "+a.getId());
                            for(int r=1;r<=ceiling;r++) {
                                var rows=SkillComparison.values(a,r,level);
                                h.assertTrue(rows.size()==a.damageFormulas().size()+a.supportAmounts().size()
                                        +HeroArchiveScreen.costs(a,r).size()*2 && rows.stream().allMatch(v->Double.isFinite(v.value())),
                                        "All legal rank components "+a.getId());
                            }
                        }
                        var key = SkillDiagram.key(a.getId());
                        h.assertTrue(entries.has(key), locale + " missing " + key);
                        for (int width : new int[]{140, 160, 360, 1280}) {
                            var route = SkillDiagram.layoutText(font, width, entries.get(key).getAsString());
                            h.assertTrue(route != null && route.steps().size() == 3 && route.cell() * 3 <= width,
                                    "Invalid diagram " + locale + " " + key);
                            for (var step : route.steps()) {
                                h.assertTrue(!step.isEmpty() && 13 + step.size() * 12 <= route.height()
                                                && step.stream().allMatch(line -> font.width(line) <= route.cell()),
                                        "Clipped diagram " + locale + " " + width + " " + key);
                            }
                        }
                    }
                }
            } catch (IOException e) {
                throw new AssertionError(file, e);
            }
        }
        for (int index = 2; index <= 5; index++) {
            var skill = FirstGroupSkills.node(CharacterType.HUZUO.getId(), index);
            for (int rank = 1; rank <= skill.maxRank(); rank++) {
                var costs = HeroArchiveScreen.costs(skill, rank);
                h.assertTrue(costs.size() == 2 && !costs.get(0).equals(costs.get(1)), "Twin resource rows");
            }
        }
        var q = HeroArchiveScreen.costs(FirstGroupSkills.node("huzuo", 2), 1);
        h.assertTrue(q.getFirst().mana()==35 && q.getFirst().cooldownTicks()==160
                && q.getLast().mana()==40 && q.getLast().cooldownTicks()==180, "Body-dependent Q costs " + q);
        for (var role : CharacterType.playableValues()) {
            var list = FirstGroupSkills.candidates(role.getId());
            for (var a : list) {
                h.assertTrue(HeroArchiveScreen.status(a, null) == CANDIDATE, "Offline skill marked as equipped");
                h.assertTrue(HeroArchiveScreen.status(a, Map.of()) == (a.baseAvailable() ? FREE : CANDIDATE),
                        "Unlearned skill " + a.getId());
            }
            for (int mask = 0; mask < 8; mask++) {
                var ranks = new HashMap<String, Integer>();
                for (int index : new int[]{mask & 1, 2, 3, 4 + ((mask >> 1) & 1), 6 + ((mask >> 2) & 1)})
                    ranks.put(list.get(index).getId(), 1);
                for (var a : list) {
                    var expected = ranks.containsKey(a.getId()) ? CARRIED : LOCKED;
                    h.assertTrue(HeroArchiveScreen.status(a, ranks) == expected, "Branch " + mask + " " + a.getId());
                }
                h.assertTrue(HeroArchiveScreen.firstCarried(role, ranks) == 2, "Prefer learned Q");
                ranks.remove(list.get(2).getId());
                h.assertTrue(HeroArchiveScreen.status(list.get(2), ranks) == CANDIDATE
                        && HeroArchiveScreen.firstCarried(role, ranks) == 3, "W must not lock Q");
            }
        }
    }
}
