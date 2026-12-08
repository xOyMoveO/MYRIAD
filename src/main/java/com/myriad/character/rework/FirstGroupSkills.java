package com.myriad.character.rework;

import com.google.gson.JsonParser;
import com.myriad.character.CharacterType;
import com.myriad.character.Skill;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilitySkill.Definition;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Batch binding and rank validation only; mechanics live in individual role/skill classes. */
public final class FirstGroupSkills {
    private FirstGroupSkills() {}
    private static final String RESOURCE_PREFIX = "data/myriad/role_rework/";
    private static final String SECOND_GROUP_RESOURCE = "second_group";

    // Historical class name is retained for saved/network entry points; registration is derived from CharacterType.
    public static final Set<String> SECOND_GROUP;
    public static final Set<String> ROLES;
    private static final Map<String, List<AbilitySkill>> BY_ROLE = new LinkedHashMap<>();
    private static final Map<String, AbilitySkill> BY_ID = new LinkedHashMap<>();
    private static final Map<String, String> SOURCE_BY_ID = new LinkedHashMap<>();

    static {
        try {
            var playable = CharacterType.playableValues();
            var roleById = new LinkedHashMap<String, CharacterType>();
            var rolesByResource = new LinkedHashMap<String, List<String>>();
            var secondGroup = new LinkedHashSet<String>();
            for (var type : playable) {
                String id = type.getId();
                String resource = type.skillDefinitionResource();
                if (id == null || id.isBlank()) {
                    throw new IllegalStateException("Playable CharacterType " + type.name() + " has blank id");
                }
                if (roleById.putIfAbsent(id, type) != null) {
                    throw new IllegalStateException("Duplicate playable CharacterType id: " + id);
                }
                if (resource == null || resource.isBlank() || type.skillBinder() == null) {
                    throw new IllegalStateException(
                            "Incomplete CharacterType skill registration for role '" + id
                                    + "' (resource=" + resource + ", binder=" + type.skillBinder() + ")");
                }
                rolesByResource.computeIfAbsent(resource, key -> new ArrayList<>()).add(id);
                if (SECOND_GROUP_RESOURCE.equals(resource)) {
                    secondGroup.add(id);
                }
            }
            ROLES = Collections.unmodifiableSet(new LinkedHashSet<>(roleById.keySet()));
            SECOND_GROUP = Collections.unmodifiableSet(secondGroup);

            for (var entry : rolesByResource.entrySet()) {
                String resource = entry.getKey();
                String resourcePath = RESOURCE_PREFIX + resource + ".json";
                try (var stream = FirstGroupSkills.class.getResourceAsStream("/" + resourcePath)) {
                    if (stream == null) {
                        throw new IllegalStateException(
                                "Missing skill definition resource '" + resourcePath + "' for roles " + entry.getValue());
                    }
                    var doc = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
                    for (var raw : doc.getAsJsonArray("skills")) {
                        var d = raw.getAsJsonObject();
                        int[] cooldowns = d.getAsJsonArray("cooldowns").asList().stream().mapToInt(e -> e.getAsInt()).toArray();
                        String role = d.get("role").getAsString();
                        String id = d.get("id").getAsString();
                        int index = d.get("index").getAsInt();
                        var definition = new Definition(id, role, index, d.get("maxRank").getAsInt(), d.get("mana").getAsFloat(),
                                cooldowns, d.get("name").getAsString(), d.get("description").getAsString(), d.get("iconAlias").getAsString());
                        CharacterType roleType = roleById.get(role);
                        if (roleType == null) {
                            throw new IllegalArgumentException(
                                    "Unknown role '" + role + "' for skill '" + id + "' in " + resourcePath);
                        }
                        if (!resource.equals(roleType.skillDefinitionResource())) {
                            throw new IllegalArgumentException(
                                    "Role '" + role + "' skill '" + id + "' in " + resourcePath
                                            + " does not match declared CharacterType source " + roleType.skillDefinitionPath());
                        }
                        AbilitySkill node = roleType.bindSkill(definition);
                        if (node == null || !id.equals(node.getId()) || !role.equals(node.role())
                                || node.index() != index || index < 0 || index > 7
                                || BY_ID.putIfAbsent(node.getId(), node) != null) {
                            String boundId = node == null ? "null" : node.getId();
                            String boundRole = node == null ? "null" : node.role();
                            int boundIndex = node == null ? -1 : node.index();
                            throw new IllegalArgumentException(
                                    "Invalid skill binding for role '" + role + "' skill '" + id + "' from " + resourcePath
                                            + " (bound id=" + boundId + ", role=" + boundRole + ", index=" + boundIndex + ")");
                        }
                        SOURCE_BY_ID.put(id, resourcePath);
                        BY_ROLE.computeIfAbsent(node.role(), key -> new ArrayList<>()).add(node);
                    }
                }
            }

            for (var roleType : playable) {
                String role = roleType.getId();
                var nodes = BY_ROLE.get(role);
                if (nodes == null || nodes.size() != 8) {
                    throw new IllegalArgumentException(
                            "Incomplete skill graph for role '" + role + "' from " + roleType.skillDefinitionPath()
                                    + ": expected 8 candidates, found " + (nodes == null ? 0 : nodes.size()));
                }
                nodes.sort(Comparator.comparingInt(AbilitySkill::index));
                for (int i = 0; i < 8; i++) {
                    var node = nodes.get(i);
                    int expectedCap = i < 4 ? 5 : i < 6 ? 7 : 3;
                    if (node.index() != i || node.maxRank() != expectedCap) {
                        throw new IllegalArgumentException(
                                "Invalid category/cap for role '" + role + "' skill '" + node.getId()
                                        + "' from " + SOURCE_BY_ID.get(node.getId())
                                        + ": index=" + node.index() + " (expected " + i
                                        + "), maxRank=" + node.maxRank() + " (expected " + expectedCap + ")");
                    }
                }
                BY_ROLE.put(role, List.copyOf(nodes));
            }
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }
    public static boolean active(String id){return id!=null&&ROLES.contains(id);}
    public static List<AbilitySkill> candidates(String role){return BY_ROLE.getOrDefault(role,List.of());}
    public static String definitionResource(String skillId){return SOURCE_BY_ID.get(skillId);}
    public static AbilitySkill byId(String id){return BY_ID.get(id);}
    public static AbilitySkill node(String role,int index){var list=candidates(role);return index>=0&&index<list.size()?list.get(index):null;}
    public static int opposite(int index){return switch(index){case 0->1;case 1->0;case 4->5;case 5->4;case 6->7;case 7->6;default->-1;};}
    public static AbilitySkill selected(String role,int first,Map<String,Integer> ranks){
        AbilitySkill a=node(role,first),b=node(role,first+1);
        return b!=null&&ranks.getOrDefault(b.getId(),0)>0?b:a;
    }
    public static Skill resolve(CharacterType role,int slot,Map<String,Integer> ranks){
        if(role==null)return null;
        if(!active(role.getId()))return role.skill(slot);
        return switch(slot){case 0->node(role.getId(),2);case 1->node(role.getId(),3);
            case 2->selected(role.getId(),4,ranks);case 3->selected(role.getId(),6,ranks);default->null;};
    }
    public static int passiveRank(int level) {
        return 1 + (Math.clamp(level, 1, 13) - 1) / 3;
    }

    public static int spentPoints(Map<String,Integer> ranks, boolean automatic) {
        return ranks.entrySet().stream().filter(entry -> {
            var node = byId(entry.getKey());
            return !automatic || node == null || !node.isPassive();
        }).mapToInt(entry -> Math.max(0, entry.getValue())).sum();
    }

    public static String learnError(String role,Map<String,Integer> ranks,int points,int level,String id) {
        return learnError(role, ranks, points, level, id, true);
    }

    public static String learnError(String role,Map<String,Integer> ranks,int points,int level,String id, boolean automatic){
        AbilitySkill n=byId(id);if(n==null||!n.role().equals(role))return "message.myriad.g1.invalid_skill";
        int current=ranks.getOrDefault(id,0);
        if(current>=n.maxRank())return "message.myriad.skill_max";
        int other=opposite(n.index());
        if(other>=0&&ranks.getOrDefault(node(role,other).getId(),0)>0)return "message.myriad.g1.branch_locked";
        if(automatic && n.isPassive()) return current == 0 ? null : "message.myriad.passive_selected";
        if(points<=0)return "message.myriad.no_skill_points";
        // One point per level; ultimates keep the established 4/8/12 unlock cadence.
        int gate=n.isUltimate()?new int[]{4,8,12}[Math.min(current,2)]:current+1;
        if(level<gate)return "message.myriad.g1.level_gate";
        int spent=spentPoints(ranks, automatic);
        return spent>=Math.min(20,Math.max(1,level))?"message.myriad.no_skill_points":null;
    }
}
