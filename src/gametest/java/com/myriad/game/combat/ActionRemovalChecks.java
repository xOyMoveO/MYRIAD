package com.myriad.game.combat;

import com.google.gson.JsonParser;
import com.myriad.character.CharacterType;
import com.myriad.combat.VanillaMeleeAttack;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import net.minecraft.gametest.framework.GameTestHelper;

/** Guard against stale compiled actions/resources returning to a distribution. */
public final class ActionRemovalChecks {
    private ActionRemovalChecks() { }
    public static void verify(GameTestHelper h) {
        var loader = ActionRemovalChecks.class.getClassLoader();
        var retiredTypes = List.of(
                "client/animation/AnimationPoseBlend", "client/animation/AnimationRotations",
                "client/animation/BlenderAnimationLibrary", "client/animation/BlenderBoneAnimation",
                "client/animation/BlenderPlayerRig", "client/animation/CombatAnimation",
                "client/animation/CombatAnimationController", "client/animation/CombatAnimationRegistry",
                "client/animation/WeaponGripCalibration", "combat/CombatAnimations",
                "combat/CombatAnimationPolicy", "combat/ComboSequence", "network/CombatAnimationPayload",
                "mixin/CombatHandAnimationMixin", "mixin/CombatPlayerAnimationMixin",
                "mixin/CombatItemAnimationMixin", "mixin/ItemStackGripAccessor", "mixin/ItemLayerGripAccessor");
        for (String type : retiredTypes) {
            h.assertTrue(loader.getResource("com/myriad/" + type + ".class") == null,
                    "Removed player-action class must not be loadable: " + type);
        }
        for (String resource : List.of("animations/index.json", "blender_animations/index.json", "weapon_grips.json")) {
            h.assertTrue(loader.getResource("assets/myriad/" + resource) == null,
                    "Removed player-action resource must not be loadable: " + resource);
        }
        try (var stream = loader.getResourceAsStream("myriad.mixins.json")) {
            h.assertTrue(stream != null, "Normal gameplay mixins remain registered");
            var json = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            // 26.3 creates packet-spawned entities with EntitySpawnRequest(LOAD, true) natively;
            // the old ClientEntitySpawnMixin redirect no longer has a target.
            var clients = json.getAsJsonArray("client").asList().stream().map(v -> v.getAsString().replaceFirst("^client[.]", "")).toList();
            h.assertTrue(clients.containsAll(List.of("ClientInputAccessor", "GuiGraphicsExtractorAccessor", "PlayerTabOverlayMixin", "ShuoHeldLightMixin", "ClientAttackTimeMixin", "YikeArmPoseMixin",
                    "MyriadKeyboardMixin", "MyriadMouseMixin", "MyriadMinecraftClientMixin", "ChatComponentMixin",
                    "ChatListenerMixin", "ChatScreenMixin", "CommandSuggestionsMixin", "GuiMessageMixin", "MyriadLocalPlayerMixin", "LocalLeapTravelMixin",
                    "MyriadHandRendererMixin", "MyriadCameraMixin", "RivetWorldRollMixin", "MyriadLivingRendererMixin", "MyriadNameTagMixin")),
                    "Required gameplay client hooks remain registered alongside other client hooks");
            var common = json.getAsJsonArray("mixins").asList().stream().map(v -> v.getAsString()).toList();
            for (String type : retiredTypes) {
                if (!type.startsWith("mixin/")) continue;
                String mixin = type.substring("mixin/".length());
                h.assertTrue(!clients.contains(mixin) && !common.contains(mixin),
                        "Retired player-action mixin must not be registered: " + mixin);
            }
        } catch (java.io.IOException e) { throw new IllegalStateException(e); }
        var customBasic = Set.of("xuanchen", "hanze", "qingluo", "yunsheng", "yike", "luoxia", "jie", "qinuo", "huzuo");
        for (var role : CharacterType.values()) {
            h.assertTrue(VanillaMeleeAttack.usesVanilla(role) == !customBasic.contains(role.getId()),
                    "Removing actions must not reroute specialized basic attacks: " + role.getId());
        }
        h.assertTrue(!VanillaMeleeAttack.usesVanilla(null), "Unselected players remain vanilla, without a mod attack route");
        System.out.println("[MYRIAD-ACTION-REMOVAL] PASS: no retired player-action classes/assets/mixins, current roster attack routes preserved; new Night Shadow local first-person view is separate");
    }
}
