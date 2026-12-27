package com.myriad.game.intro;

import java.time.LocalDate;
import java.util.*;

/** Local only. Standard, challenge, guided and assisted attempts never share a record key. */
public final class RecordBook {
    public static final List<String> REWARDS=List.of("初入万象 · 初境纪念徽章","三色星辉头像框","星途行者",
            "银色试炼徽章","金色试炼徽章","星轨头像框","万象试炼者 · 动态纪念徽章");
    public static final List<String> RULES=List.of("完成天刑首课","完成三人课程","八章通过","首次 S","首次 SSS","八专项全 S","八专项全 SSS");
    public record Run(int score,int ticks,int streak,String date) {}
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

    public static String grade(int score) {
        return score<60?"未通过":score<70?"C":score<80?"B":score<90?"A":score<95?"S":score<100?"SS":"SSS";
    }
    public static int score(int points,boolean terminal) { return Math.clamp((long)points*5,0,terminal?100:59); }

    public void record(Course course,Exercise.Mode mode,boolean assisted,int score,int ticks,int streak) {
        String key=course.id()+"/"+course.hero()+"/"+mode+"/"+course.version()+"/"+(assisted?"assist":"normal");
        records.computeIfAbsent(key,k->new History()).add(new Run(score,Math.max(1,ticks),streak,LocalDate.now().toString()));
    }

    void validate() {
        for (int id:badges) if (id<0 || id>=REWARDS.size()) throw new IllegalArgumentException("Reward");
        for (var entry:records.entrySet()) {
            var key=entry.getKey().split("/",-1);
            var h=entry.getValue();
            if (key.length!=5 || !Exercise.all().containsKey(key[0]) || key[0].equals("p06")
                    || !com.myriad.character.FirstGroupSkills.active(key[1]) || !key[3].equals("1")
                    || !Set.of("normal","assist").contains(key[4]) || h.attempts<1 || h.recent.size()>10
                    || h.recent.size()>h.attempts || h.fastest<0 || h.longest<0) throw new IllegalArgumentException("Record");
            Exercise.Mode.valueOf(key[2]);
            if (!h.firstPerfect.isEmpty()) LocalDate.parse(h.firstPerfect);
            var runs=new ArrayList<>(h.recent);
            runs.add(h.best);
            for (Run run:runs) {
                if (run.score<0 || run.score>100 || run.ticks<1 || run.streak<0 || run.streak>20)
                    throw new IllegalArgumentException("Score");
                LocalDate.parse(run.date);
            }
        }
    }

    public void unlock(TrialStore.Progress p) {
        if (p.completed) badges.add(0);
        if (p.practised.containsAll(List.of("intro.thunder","intro.sunset","intro.dew"))) badges.add(1);
        var best=new HashMap<String,Integer>();
        records.forEach((key,v)->{
            var parts=key.split("/");
            if (parts[4].equals("normal") && !parts[2].equals("GUIDED") && parts[3].equals("1"))
                best.merge(parts[0],v.best.score,Math::max);
        });
        if (best.entrySet().stream().filter(e->e.getKey().startsWith("p") && e.getValue()>=60).count()==8) badges.add(2);
        if (best.values().stream().anyMatch(s->s>=90)) badges.add(3);
        if (best.containsValue(100)) badges.add(4);
        var scores=best.entrySet().stream().filter(e->e.getKey().startsWith("s")).map(Map.Entry::getValue).toList();
        if (scores.size()==8 && Collections.min(scores)>=90) badges.add(5);
        if (scores.size()==8 && Collections.min(scores)==100) badges.add(6);
    }
}
