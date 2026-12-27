package com.myriad.game.intro;

import com.google.gson.Gson;
import com.myriad.character.FirstGroupSkills;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Ordered, finite steps only. No expressions, commands, data packs or client-authored events. */
public record Course(String id, int version, String hero, String prelearn, String skill, String ultimate, List<Step> steps) {
    public enum Step {
        MOVE("沿星轨走到人偶面前"), BASIC("瞄准人偶，用 {attack} 普攻"),
        LEARN("按 {hub} 打开界枢，双击学习雷电劫"), CAST("瞄准人偶，按 {skill} 施放雷电劫"),
        HIT("已施放，等待命中。若挥空，请对准人偶再施放"),
        POWER("按 {hub} 打开界枢，购买一点力量"), BUY("在演武台打开商店，购买回灵丹"),
        DRINK("按 {belt} 服用回灵丹，满蓝先用雷电劫"), GATHER("瞄准前方青旗，按住 {signal} 选择集合"),
        ARRIVE("守星者已接单，等待队友走到青旗"), ULT("跟随兵线，按 {ult} 并点选对手脚下，让神雷命中"),
        TOWER("兵线进圈再普攻拆塔，红线锁定时后退"), CORE("塔已破，跟随兵线普攻击破水晶"),
        NEAR("站在金线旁，用 {attack} 蓄力射中近靶"),
        FAR("保持十格以上，射中远靶"), SWEET("亮起甜区时松弦，强化箭需命中"),
        TRACK("瞄准横移人偶的前方，预判命中"), BACKSTEP("靠近对手，按 {skill} 斜照撤步拉开距离"),
        KILL("在六格外用流霞箭亲自击败对手"),
        HEAL("面向受伤的守星者，按 {first} 直疗"),
        BLOOM("用 {major} 在守星者脚下布阵，再用 {first} 点苞绽放"),
        RESCUE("转向血量更低的另一位队友，用 {first} 救援"),
        PROTECT("跟上守星者，用 {first} 治疗，再击退对手"),
        DRILL("试炼进行中"), DONE("初境结业 · 按 Esc 返回");
        public final String hint;
        Step(String hint) { this.hint = hint; }
    }

    public Course {
        steps = List.copyOf(steps);
        if (version != ("p06".equals(id) ? 2 : 1) || !id.matches("[a-z0-9.]+") || steps.isEmpty() || steps.getLast() != Step.DONE
                || new HashSet<>(steps).size() != steps.size()
                || steps.indexOf(Step.HIT) >= 0 && (!steps.contains(Step.CAST) || steps.indexOf(Step.CAST) + 1 != steps.indexOf(Step.HIT)))
            throw new IllegalArgumentException("Invalid course " + id);
        for (String key : List.of(prelearn, skill, ultimate)) {
            var node = FirstGroupSkills.byId(key);
            if (node == null || !node.role().equals(hero)) throw new IllegalArgumentException("Unknown skill " + key);
        }
    }

    public static Map<String,Course> load() {
        try (var input = Course.class.getResourceAsStream("/data/myriad/intro/courses.json")) {
            var result = new LinkedHashMap<String,Course>();
            var list = new Gson().fromJson(new InputStreamReader(Objects.requireNonNull(input), StandardCharsets.UTF_8), Course[].class);
            for (var row : list) if (result.put(row.id, row) != null) throw new IllegalArgumentException("Duplicate " + row.id);
            if (!result.keySet().equals(Set.of("intro.thunder","intro.sunset","intro.dew")))
                throw new IllegalArgumentException("Incomplete introduction");
            for (var course : result.values()) {
                if (course.steps.getFirst()!=Step.MOVE || course.steps.contains(Step.DRILL)
                        || course.steps.indexOf(Step.GATHER)<0
                        || course.steps.indexOf(Step.ARRIVE)!=course.steps.indexOf(Step.GATHER)+1)
                    throw new IllegalArgumentException("Unreachable rally in "+course.id);
            }
            return Collections.unmodifiableMap(result);
        } catch (Exception e) { throw new IllegalStateException("Invalid trial definitions", e); }
    }

    /** One instance per server run. Only the most recently committed cast can complete a hit. */
    public static final class Cursor {
        private final List<Step> steps;
        private int index, token;
        public Cursor(Course course, String checkpoint) {
            steps = course.steps;
            for (int i=0; i<steps.size(); i++) if (steps.get(i).name().equals(checkpoint)) index = i;
        }
        public void skip() { if (current()!=Step.DONE) index++; }
        public Step current() { return steps.get(index); }
        public boolean accept(Step fact, int instance) {
            if (fact == Step.CAST && instance > token && (current() == Step.CAST || current() == Step.HIT)) {
                token = instance;
                if (current() == Step.HIT) return false;
            } else if (fact == Step.CAST || fact == Step.HIT && (token == 0 || instance != token)) return false;
            if (fact != current() || fact == Step.DONE) return false;
            index++;
            return true;
        }
    }
}
