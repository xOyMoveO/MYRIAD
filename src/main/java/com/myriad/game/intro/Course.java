package com.myriad.game.intro;

import com.google.gson.Gson;
import com.myriad.character.FirstGroupSkills;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Ordered, finite steps only. No expressions, commands, data packs or client-authored events. */
public record Course(String id, int version, String hero, String prelearn, String skill, String ultimate, List<Step> steps) {
    public enum Step {
        MOVE("follow_the_stars_to_the_dummy"), BASIC("aim_at_the_dummy_and_attack_with"),
        LEARN("open_hub_double_click_to_learn_lightning"), CAST("aim_at_the_dummy_and_cast_with"),
        HIT("wait_for_impact_aim_and_cast_again"),
        POWER("open_hub_and_buy_one_strength"), BUY("buy_a_mana_pill_on_the_platform"),
        DRINK("use_belt_for_mana_cast_first_if"), GATHER("hold_signal_and_rally_at_the_blue"),
        ARRIVE("wait_for_warden_to_reach_the_flag"), ULT("follow_the_wave_press_ult_and_target"),
        TOWER("follow_minions_and_attack_retreat_if_marked"), CORE("follow_the_wave_and_attack_the_crystal"),
        NEAR("charge_attack_by_the_gold_line_and"),
        FAR("hit_the_far_target_from_at_least"), SWEET("release_in_the_sweet_spot_and_land"),
        TRACK("lead_the_moving_target"), BACKSTEP("approach_then_skill_to_step_back"),
        KILL("finish_the_enemy_with_an_arrow_from"),
        HEAL("face_the_injured_warden_and_heal_with"),
        BLOOM("place_major_at_warden_s_feet_then"),
        RESCUE("turn_and_heal_the_weaker_ally_with"),
        PROTECT("follow_warden_heal_with_first_and_repel"),
        DRILL("trial_in_progress"), DONE("course_complete_esc_back");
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
