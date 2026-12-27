package com.myriad.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.MyriadClient;
import com.myriad.client.input.SkillKeyDraft;
import com.myriad.client.input.SkillKeyGuide;
import com.myriad.client.overlay.KeyHintOverlay;
import com.myriad.client.state.ClientPreferences;
import com.myriad.network.NetworkSetup;
import com.myriad.network.payload.TrainingCastPayload;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.FriendlyByteBuf;

/** Physical-client checks in the isolated GameTest instance. Restore mappings and options even after a failure. */
public final class SkillKeyGuideChecks {
    private SkillKeyGuideChecks() {}

    public static void verify(ClientAssertions check) {
        var options = Minecraft.getInstance().options;
        var slots = KeyHintOverlay.skills();
        var original = slots.stream().map(slot -> KeyMappingHelper.getBoundKeyOf(slot.binding())).toList();
        var others = Arrays.stream(options.keyMappings).filter(m -> slots.stream().noneMatch(s -> s.binding() == m)).toList();
        var unrelated = others.stream().map(KeyMapping::saveString).toList();
        var file = options.getFile().toPath();
        byte[] bytes;
        try { bytes = Files.exists(file) ? Files.readAllBytes(file) : null; }
        catch (IOException error) { throw new AssertionError(error); }
        var pick = ClientDataHolder.pickState();
        try {
            var profile = UUID.randomUUID();
            var dir = Files.createTempDirectory("myriad-key-guide-test-");
            var prefs = new ClientPreferences(dir, 480, 270);
            for (var slot : slots) slot.binding().setKey(InputConstants.UNKNOWN);
            KeyMapping.resetMapping();
            var empty = new SkillKeyDraft(options);
            check.assertTrue(slots.size() == 4 && slots.stream().noneMatch(s -> s.binding() == MyriadClient.KEY_SKILL_F),
                    "A1: exactly four active bindings");
            check.assertTrue(empty.valid() && slots.stream().noneMatch(s -> empty.proposed(s.slot() - 1).equals(InputConstants.UNKNOWN)),
                    "A1: empty map has four distinct available suggestions");
            for (var busy : new KeyMapping[]{options.keyHotbarSlots[0], options.keyAttack, options.keyUp,
                    MyriadClient.KEY_INFO, MyriadClient.KEY_SUPPLY_VISION}) {
                empty.choose(0, KeyMappingHelper.getBoundKeyOf(busy));
                check.assertTrue(!empty.valid() && empty.conflict(0) != null, "A2: occupied " + busy.getName());
            }
            empty.choose(0, empty.proposed(1));
            check.assertTrue(!empty.valid() && empty.conflict(1) != null, "A2: duplicate draft");
            empty.choose(0, InputConstants.UNKNOWN);
            check.assertTrue(empty.valid(), "A2: leaving an empty slot is allowed");
            var side = InputConstants.Type.MOUSE.getOrCreate(InputConstants.MOUSE_BUTTON_4);
            slots.getFirst().binding().setKey(side);
            KeyMapping.resetMapping();
            check.assertTrue(!empty.apply(prefs, profile), "A2: stale draft cannot overwrite later changes");
            var partial = new SkillKeyDraft(options);
            partial.choose(0, InputConstants.UNKNOWN);
            check.assertTrue(partial.current(0).equals(side) && partial.proposed(0).equals(side), "A1: preserve mouse");
            check.assertTrue(partial.apply(prefs, profile), "A1: apply and read back all four keys");
            var complete = new SkillKeyDraft(options);
            check.assertTrue(KeyHintOverlay.unboundSkills().isEmpty() && !complete.apply(prefs, profile),
                    "A1: complete map needs no changes");
            var saved = new ClientPreferences(dir, 480, 270);
            check.assertTrue(saved.keyGuide(profile).assigned().size() == 3 && !saved.keyGuide(UUID.randomUUID()).offered(),
                    "A2: profile-scoped undo after restart");
            var changed = InputConstants.Type.MOUSE.getOrCreate(InputConstants.MOUSE_BUTTON_5);
            slots.get(1).binding().setKey(changed);
            KeyMapping.resetMapping();
            check.assertTrue(new SkillKeyDraft(options).undo(saved, profile)
                    && KeyHintOverlay.unboundSkills().size() == 2 && slots.get(0).binding().matches(side)
                    && slots.get(1).binding().matches(changed), "A2: undo preserves the rebound and original side buttons");
            check.assertTrue(others.stream().map(KeyMapping::saveString).toList().equals(unrelated),
                    "A2: all non-skill mappings intact");
            for (int state = 0; state <= 1; state++) {
                ClientDataHolder.updatePickState(new NetworkSetup.PickStatePayload(state, "guardian", "", "", -1,
                        state == 0 ? -1 : 200, Map.of(), Map.of()));
                check.assertTrue(SkillKeyGuide.locked(), "A2: draft and countdown always take priority");
            }
            var buf = new FriendlyByteBuf(Unpooled.buffer());
            try {
                var receipt = new TrainingCastPayload("g1_fenjue_n1");
                TrainingCastPayload.CODEC.encode(buf, receipt);
                check.assertTrue(TrainingCastPayload.CODEC.decode(buf).equals(receipt) && !buf.isReadable(),
                        "Training cast receipt round-trip");
            } finally { buf.release(); }
            Files.delete(dir.resolve("myriad-client.json"));
            Files.delete(dir);
        } catch (IOException error) { throw new AssertionError(error); }
        finally {
            ClientDataHolder.updatePickState(pick);
            for (int i = 0; i < slots.size(); i++) slots.get(i).binding().setKey(original.get(i));
            KeyMapping.resetMapping();
            try {
                if (bytes == null) Files.deleteIfExists(file);
                else Files.write(file, bytes);
            } catch (IOException error) { throw new AssertionError(error); }
        }
    }
}
