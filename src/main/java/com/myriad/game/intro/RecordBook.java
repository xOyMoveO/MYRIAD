package com.myriad.game.intro;

import static com.myriad.game.intro.Exercise.intro;
import java.time.LocalDate;
import java.util.*;

/** Local only. Standard, challenge, guided and assisted attempts never share a record key. */
public final class RecordBook {
    public static final List<String> REWARDS=List.of("first_realm_medal","tricolor_frame","starwalker",
            "silver_trial_medal","gold_trial_medal","star_trail_frame","myriad_challenger_animated_medal");
    public static final List<String> RULES=List.of("finish_tianxing_s_lesson","finish_three_hero_courses","pass_eight_chapters","first_s","first_sss","s_in_all_eight_challenges","sss_in_all_eight_challenges");
    /** Serials identify three different authorized commands. Times are local active lesson ticks. */
    public record CooperationFacts(long rally, int arrived, long help, int replied, long retreat, int reunited) {
        int score(int ticks) {
            if (rally < 0 || arrived < 0 || replied < 0 || reunited < 0 || help < 0 || retreat < 0
                    || arrived > ticks || replied > ticks || reunited > ticks
                    || arrived > 0 && rally == 0
                    || (help > 0) != (replied > 0)
                    || replied > 0 && (arrived == 0 || help <= rally || replied <= arrived)
                    || retreat > 0 && (replied == 0 || retreat <= help)
                    || reunited > 0 && (retreat == 0 || reunited <= replied))
                throw new IllegalArgumentException("Invalid P06 sequence");
            return reunited > 0 ? 100 : replied > 0 ? 59 : arrived > 0 ? 30 : 0;
        }
    }
    public record Run(int score,int ticks,int streak,String date,CooperationFacts cooperation) {}
    public static final class History {
        public int attempts, fastest, longest;
        public Run best;
        public String firstPerfect="";
        public List<Run> recent=new ArrayList<>();
        void add(Run r) {
            attempts++;
            if (best==null || r.score>best.score || r.score==best.score && (r.ticks<best.ticks
                    || r.ticks==best.ticks && r.streak>best.streak)) best=r;
            if (r.score>=60 && (fastest==0 || fastest>r.ticks)) fastest=r.ticks;
            longest=Math.max(longest,r.streak);
            if (r.score==100 && firstPerfect.isEmpty()) firstPerfect=r.date;
            recent.addFirst(r);
            if (recent.size()>10) recent.removeLast();
        }
    }
    public Map<String,History> records=new TreeMap<>();
    public Set<Integer> badges=new TreeSet<>();

    public static String displayGrade(int score) {
        return score < 60 ? intro("not_passed") : grade(score);
    }
    public static String grade(int score) {
        return score<60?"未通过":score<70?"C":score<80?"B":score<90?"A":score<95?"S":score<100?"SS":"SSS";
    }
    public static int score(int points,boolean terminal) { return Math.clamp((long)points*5,0,terminal?100:59); }

    public void record(Course course,Exercise.Mode mode,boolean assisted,int score,int ticks,int streak) {
        record(course,mode,assisted,score,ticks,streak,null);
    }

    void record(Course course,Exercise.Mode mode,boolean assisted,int score,int ticks,int streak,CooperationFacts facts) {
        if (course.id().equals("p06") != (facts != null) || facts != null && facts.score(ticks) != score)
            throw new IllegalArgumentException("Missing P06 facts");
        String key=course.id()+"/"+course.hero()+"/"+mode+"/"+course.version()+"/"+(assisted?"assist":"normal");
        records.computeIfAbsent(key,k->new History()).add(new Run(score,Math.max(1,ticks),streak,LocalDate.now().toString(),facts));
    }

    void validate() {
        for (int id:badges) if (id<0 || id>=REWARDS.size()) throw new IllegalArgumentException("Reward");
        for (var entry:records.entrySet()) {
            var key=entry.getKey().split("/",-1);
            var h=entry.getValue();
            if (key.length!=5 || !Exercise.all().containsKey(key[0]) || !com.myriad.character.FirstGroupSkills.active(key[1])
                    || !key[3].equals(String.valueOf(Exercise.all().get(key[0]).version()))
                    || !Set.of("normal","assist").contains(key[4]) || h.attempts<1 || h.recent.size()>10
                    || h.recent.size()>h.attempts || h.fastest<0 || h.longest<0) throw new IllegalArgumentException("Record");
            Exercise.Mode.valueOf(key[2]);
            if (!h.firstPerfect.isEmpty()) LocalDate.parse(h.firstPerfect);
            var runs=new ArrayList<>(h.recent);
            runs.add(h.best);
            for (Run run:runs) {
                if (run.score<0 || run.score>100 || run.ticks<1 || run.streak<0 || run.streak>20)
                    throw new IllegalArgumentException("Score");
                if (key[0].equals("p06") != (run.cooperation != null)
                        || run.cooperation != null && (run.cooperation.score(run.ticks) != run.score
                        || run.score > h.best.score || h.recent.isEmpty())) throw new IllegalArgumentException("P06 facts");
                LocalDate.parse(run.date);
            }
        }
    }

    private Map<String,Integer> eligible() {
        var best=new HashMap<String,Integer>();
        records.forEach((key,v)->{
            var parts=key.split("/");
            if (parts[4].equals("normal") && !parts[2].equals("GUIDED") && parts[3].equals(String.valueOf(Exercise.all().get(parts[0]).version())))
                best.merge(parts[0],v.best.score,Math::max);
        });
        return best;
    }

    boolean eightChapters() { return eightChapters(eligible()); }

    private static boolean eightChapters(Map<String,Integer> best) {
        for (int n=1;n<=8;n++) if (best.getOrDefault("p0"+n,0)<60) return false;
        return true;
    }

    public void unlock(TrialStore.Progress p) {
        if (p.completed) badges.add(0);
        if (p.practised.containsAll(List.of("intro.thunder","intro.sunset","intro.dew"))) badges.add(1);
        var best=eligible();
        if (eightChapters(best)) badges.add(2);
        if (best.values().stream().anyMatch(s->s>=90)) badges.add(3);
        if (best.containsValue(100)) badges.add(4);
        var scores=best.entrySet().stream().filter(e->e.getKey().startsWith("s")).map(Map.Entry::getValue).toList();
        if (scores.size()==8 && Collections.min(scores)>=90) badges.add(5);
        if (scores.size()==8 && Collections.min(scores)==100) badges.add(6);
    }
}
