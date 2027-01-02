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
        if (!zuo.contains("35") || !zuo.contains("6") || !wei.contains("40") || !wei.contains("6.2"))
            throw new AssertionError("Translated Q costs: " + zuo + " / " + wei);
        boolean chinese = Minecraft.getInstance().getLanguageManager().getSelected().equals("zh_cn");
        var terms = com.myriad.client.hud.TermHints.matchedTerms(chinese
                ? "灵契·云笙与灵契同舟；灵契玉铃；灵契暂时失效"
                : "Verdant Dew and Night Backstab; the dew grants a shield");
        if (!terms.equals(chinese ? List.of("灵契") : List.of("dew", "shield")))
            throw new AssertionError("Localized title and mechanic separation: " + terms);
    }

    public static void verify(ClientAssertions h) {
        var font = Minecraft.getInstance().font;
        var mapping = com.myriad.MyriadClient.KEY_SKILL_W;
        var savedKey = net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper.getBoundKeyOf(mapping);
        try {
            mapping.setKey(com.mojang.blaze3d.platform.InputConstants.getKey("key.mouse.middle"));
            h.assertTrue(com.myriad.client.hud.CombatHudOverlay.skillCap(1).equals("M3")
                    && HeroPlans.skill("lingyuan", 3).contains(mapping.getTranslatedKeyMessage().getString()),
                    "Compact and full skill labels follow mouse bindings");
            mapping.setKey(com.mojang.blaze3d.platform.InputConstants.UNKNOWN);
            h.assertTrue(com.myriad.client.hud.CombatHudOverlay.skillCap(1).equals(
                    net.minecraft.network.chat.Component.translatable("hud.myriad.combat.slot", 2).getString()),
                    "An unbound skill has a slot label");
        } finally {
            mapping.setKey(savedKey);
            net.minecraft.client.KeyMapping.resetMapping();
        }
        var stat=new com.myriad.game.training.PracticeStats();
        stat.add(1,"one",1,40,20,10,false);
        stat.add(20,"two",0,60,0,0,true);
        stat.add(21,"one",1,15,2,3,false);
        var result=stat.report(2);
        h.assertTrue(result.health()==115&&result.shield()==22&&result.overflow()==13&&result.peak()==100
                &&result.largest()==60&&result.critical()==1&&result.sources().size()==2,"Separated pools and rolling 20 ticks");
        h.assertTrue(StudyScreen.ratio(8,0).equals("—"),"No made-up zero denominator");
        var packet=new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        try{
            var codec=com.myriad.network.payload.PracticeReport.CODEC;
            codec.encode(packet,result);
            h.assertTrue(codec.decode(packet).equals(result)&&!packet.isReadable(),"Private practice report round trip");
        }finally{packet.release();}
        for(var hero:CharacterType.playableValues()){
            var tooltip = HeroArchiveScreen.roleTooltip(hero, true,
                    net.minecraft.network.chat.Component.literal("History"));
            var colors = new java.util.HashSet<Integer>();
            tooltip.getVisualOrderText().accept((index, style, cp) -> {
                if (style.getColor() != null) colors.add(style.getColor().getValue());
                return true;
            });
            h.assertTrue(tooltip.getString().contains("★") && tooltip.getString().contains("History")
                    && colors.size() >= 4, "Role hover has distinct title, metadata, history and highlights " + hero);
            var pick = HeroArchiveScreen.pickTooltip(hero).getString();
            h.assertTrue(!pick.contains("★") && !pick.contains("History")
                    && pick.contains(HeroArchiveScreen.label("hoverDamage", HeroCatalog.damage(hero)).getString())
                    && pick.contains(HeroCatalog.t("focus").getString())
                    && !pick.contains(HeroCatalog.t("entry." + hero.getId()).getString())
                    && !tooltip.getString().contains(HeroCatalog.t("entry." + hero.getId()).getString()),
                    "Hover shows strengths, with tips reserved for details " + hero);
            String role=hero.getId();
            var routes=HeroPlans.guide(role).routes().split(" ");
            h.assertTrue(routes.length==3,"Three practice routes per hero");
            for(int style=0;style<3;style++){
                var plan=HeroPlans.official(role,style);
                var path=HeroPlans.route(role,plan);
                h.assertTrue(path.size()==21,"Twenty legal levels and a passive "+role+" "+style);
                String code=HeroPlans.encode(role,plan);
                h.assertTrue(plan.equals(HeroPlans.decode(role,code)) && HeroPlans.decode(role,code+"!") == null
                        && HeroPlans.decode(role.equals("shuo")?"hanze":"shuo",code)==null,"Code safety "+role);
                for(char step:routes[style].toCharArray())h.assertTrue(path.contains(
                        FirstGroupSkills.node(role,step-'0').getId()),"Combo uses only available skills");
            }
        }
        try{
            var path=java.nio.file.Files.createTempFile("archive-v1",".json");
            var legacy=new com.google.gson.JsonObject();var plans=new com.google.gson.JsonObject();
            for(int i=0;i<4;i++)plans.add("shuo/"+i,JsonParser.parseString("{\"name\":\"legacy\",\"branches\":"+i+",\"attribute\":1}"));
            legacy.add("plans",plans);legacy.add("active",JsonParser.parseString("{\"shuo\":3}"));
            java.nio.file.Files.writeString(path,legacy.toString());
            var migrated=HeroJournal.load(path);
            h.assertTrue(migrated.active("shuo")==3 && HeroJournal.SLOTS==10,"Active slot kept");
            for(int i=0;i<4;i++)h.assertTrue(migrated.plan("shuo",i).branches()==i,"Legacy slots preserved");
            var invalid = path.resolve("cannot-write-under-a-file");
            h.assertTrue(!migrated.toggle("shuo", invalid) && !migrated.favorite("shuo"), "Failed add rolled back");
            h.assertTrue(migrated.toggle("shuo", path) && HeroJournal.load(path).favorite("shuo"), "Favorite persists");
            h.assertTrue(!migrated.toggle("shuo", invalid) && migrated.favorite("shuo"), "Failed removal rolled back");
            java.nio.file.Files.delete(path);
        }catch(IOException e){throw new AssertionError(e);}
        h.assertTrue(SkillDiagram.activeStep(-1) == -1 && SkillDiagram.activeStep(0) == 0
                && SkillDiagram.activeStep(1250) == 1 && SkillDiagram.activeStep(2300) == 2
                && SkillDiagram.activeStep(Long.MAX_VALUE) == 2, "Static, start, middle, last and completed steps");
        h.assertTrue(HeroCatalog.Profile.fit(102,98).radius() == 0
                && HeroCatalog.Profile.fit(159,212).radius() > 0, "Small profiles use rows, larger screens retain the radar");
        h.assertTrue(SkillDiagram.layoutText(font, 160, "a||b") == null, "Incomplete route should be hidden");
        h.assertTrue(SkillDiagram.layoutText(font, 160, "") == null, "Missing route should be hidden");
        var fixedKey = java.util.regex.Pattern.compile("(?<![A-Za-z])[QWER]+(?:-?[AB12])?(?![A-Za-z])");
        for (String locale : List.of("zh_cn", "en_us")) {
            String file = "/assets/myriad/lang/" + locale + ".json";
            try (var reader = new InputStreamReader(Objects.requireNonNull(
                    ArchiveDiagramChecks.class.getResourceAsStream(file)), StandardCharsets.UTF_8)) {
                var entries = JsonParser.parseReader(reader).getAsJsonObject();
                for (var entry : entries.entrySet()) {
                    String key = entry.getKey();
                    if (key.startsWith("skill.myriad.") || key.startsWith("hero.guide.") || key.startsWith("archive.myriad.")
                            || key.startsWith("myriad.archive.") || key.startsWith("myriad.plan.") || key.startsWith("myriad.term.")
                            || key.startsWith("hud.myriad.") || key.startsWith("qinuo.") || key.startsWith("opera.")) {
                        h.assertTrue(!fixedKey.matcher(entry.getValue().getAsString()).find(), "Fixed skill key " + locale + " " + key);
                    }
                }
                var fullNames = entries.entrySet().stream()
                        .filter(entry -> entry.getKey().matches("(character|skill|item)\\.myriad\\.[^.]+(\\.name)?"))
                        .map(entry -> entry.getValue().getAsString()).toList();
                for (String name : fullNames) {
                    var matches = com.myriad.client.hud.TermHints.matchedTerms(name, fullNames);
                    h.assertTrue(matches.isEmpty() || matches.equals(List.of(name)),
                            "No incidental term inside localized title " + locale + " " + name);
                }
                String nameAndMechanic = locale.equals("zh_cn")
                        ? "灵契·云笙与灵契同舟；灵契玉铃；灵契暂时失效"
                        : "Verdant Dew and Night Backstab; the dew grants a shield";
                var expectedTerms = locale.equals("zh_cn") ? List.of("灵契") : List.of("dew", "shield");
                h.assertTrue(com.myriad.client.hud.TermHints.matchedTerms(nameAndMechanic, fullNames).equals(expectedTerms),
                        "Complete names do not hide real mechanics in " + locale);
                for (String key : List.of("archive.myriad.hoverDamage", "myriad.archive.welcome", "myriad.archive.focus",
                        "archive.myriad.storyAll", "archive.myriad.storyOrigin", "archive.myriad.storyWeapon",
                        "archive.myriad.storyBio", "archive.myriad.storyCraft", "archive.myriad.storyAnecdote"))
                    h.assertTrue(entries.has(key), "Hover section localization " + locale + " " + key);
                for (String axis : HeroCatalog.AXES)
                    h.assertTrue(!entries.get("myriad.archive."+axis).getAsString().isBlank(), "Named axis " + locale + axis);
                for (String state : List.of("demoPlaying","demoPaused","demoDone","demoStatic"))
                    h.assertTrue(entries.has("myriad.skill."+state), "Readable playback " + locale + state);
                var tips = new java.util.HashSet<String>();
                for (var role : CharacterType.playableValues()) {
                    var entry = entries.get("myriad.archive.entry." + role.getId()).getAsString();
                    h.assertTrue(tips.add(entry) && com.myriad.client.hud.SkillTextFormatter.splitClauses(entry).size() >= 2,
                            "Distinct multi-step opener " + locale + " " + role);
                    var info=HeroCatalog.of(role);
                    h.assertTrue(info!=null && info.aliases().contains(HeroCatalog.normalize(entries.get(role.nameKey()).getAsString()))
                            && info.aliases().contains(role.getId()),"Cross-language hero aliases "+role);
                    h.assertTrue(entries.has("myriad.archive.entry."+role.getId()) && entries.has("myriad.archive.timing."+role.getId())
                            && entries.has("hero.guide."+role.getId()),"All three guide layers "+role);
                    for (String suffix : List.of("", ".origin", ".weapon", ".quote", ".craft", ".anecdote")) {
                        String storyKey = "archive.myriad.story." + role.getId() + suffix;
                        h.assertTrue(entries.has(storyKey) && !entries.get(storyKey).getAsString().isBlank(),
                                "Complete story archive " + locale + " " + storyKey);
                    }
                    for(int axis=0;axis<6;axis++)h.assertTrue(info.band(axis)>=1 && info.band(axis)<=3
                            && FirstGroupSkills.node(role.getId(),info.source(axis))!=null,"Six sourced axes "+role);
                    for (var a : FirstGroupSkills.candidates(role.getId())) {
                        h.assertTrue(!fixedKey.matcher(a.description()).find(), "Fixed skill key in " + a.getId());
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
                            h.assertTrue(route != null && route.steps().size() == 3 && route.width() <= width,
                                    "Invalid diagram " + locale + " " + key);
                            int available = route.stacked() ? route.width() - 22 : route.width() / 3 - 6;
                            int height = route.stacked()
                                    ? 14 + route.steps().stream().mapToInt(step -> 2 + step.size()*10).sum()
                                    : 32 + route.steps().stream().mapToInt(List::size).max().orElseThrow()*12;
                            h.assertTrue(height <= route.height(), "Insufficient height for " + key);
                            for (var step : route.steps()) {
                                h.assertTrue(!step.isEmpty()
                                                && step.stream().allMatch(line -> font.width(line) <= available),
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
        h.assertTrue(q.getFirst().mana()==35 && q.getFirst().cooldownTicks()==120
                && q.getLast().mana()==40 && q.getLast().cooldownTicks()==124, "Body-dependent Q costs " + q);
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
