package com.myriad.game.intro;

import com.google.gson.Gson;
import com.myriad.character.FirstGroupSkills;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

public record Exercise(String id,String title,String hero,List<String> goals) {
    public static String intro(String key) {
        return net.minecraft.network.chat.Component.translatable("myriad.intro." + key).getString();
    }

    public String localizedTitle() { return intro(id + ".title"); }
    public String goal(int index) { return intro(id + ".goal" + index); }

    public enum Mode { GUIDED, STANDARD, CHALLENGE }
    public Exercise {
        goals=List.copyOf(goals);
        if (!id.matches("p0[1-8]|s[1-8]") || title.isBlank() || !FirstGroupSkills.active(hero)
                || goals.size()!=(id.startsWith("p")?3:1)) throw new IllegalArgumentException("Invalid exercise "+id);
    }
    public int version() { return id.equals("p06") ? 2 : 1; }
    public boolean challenge() { return id.startsWith("s"); }
    public boolean fixedHero() { return id.equals("s3") || id.equals("s5"); }
    public Course asCourse(String selected) {
        String role=fixedHero() || !FirstGroupSkills.active(selected) ? hero : selected;
        return new Course(id,version(),role,FirstGroupSkills.node(role,2).getId(),FirstGroupSkills.node(role,3).getId(),
                FirstGroupSkills.node(role,6).getId(),List.of(Course.Step.DRILL,Course.Step.DONE));
    }
    private static Map<String,Exercise> definitions;
    public static synchronized Map<String,Exercise> all() {
        if (definitions==null) definitions=read();
        return definitions;
    }
    private static Map<String,Exercise> read() {
        try (var input=Exercise.class.getResourceAsStream("/data/myriad/intro/exercises.json")) {
            var cards=new Gson().fromJson(new InputStreamReader(Objects.requireNonNull(input),StandardCharsets.UTF_8),Exercise[].class);
            var map=new LinkedHashMap<String,Exercise>();
            for (var card:cards) if (map.put(card.id,card)!=null) throw new IllegalArgumentException("Duplicate "+card.id);
            if (map.size()!=16) throw new IllegalArgumentException("Incomplete exercise catalogue");
            return Collections.unmodifiableMap(map);
        } catch (Exception e) { throw new IllegalStateException("Invalid exercises",e); }
    }
}
