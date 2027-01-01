package com.myriad.client.gui;

import com.myriad.client.ClientAssertions;
import com.myriad.client.gui.lobby.MapFacilityEditorScreen;
import com.myriad.client.gui.choice.StructuredDetailView;
import com.myriad.client.hud.SkillHoverDetails;
import com.myriad.client.overlay.RewardFloater;
import com.myriad.network.payload.RewardFloatPayload;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

public final class UiReviewChecks {
    private UiReviewChecks() {}

    public static void verify(ClientAssertions h) {
        for (String s : List.of("", "-2", "1.2.3", "NaN", "Infinity", "1000.01", "1e2", "0x1"))
            h.assertTrue(JiarenSettingsScreen.defense(s) < 0, "Reject malformed defense " + s);
        for (String s : List.of("0", "150", "80.5", "1000", ".5"))
            h.assertTrue(JiarenSettingsScreen.defense(s) == Float.parseFloat(s), "Preserve defense " + s);
        h.assertTrue(MapFacilityEditorScreen.validId("aa-B_17") && MapFacilityEditorScreen.validId("z".repeat(32)), "Valid facility ids");
        for (String s : List.of("bad id", "", "z".repeat(33), "中文"))
            h.assertTrue(!MapFacilityEditorScreen.validId(s), "Reject facility id " + s);
        var a = new RewardFloatPayload(7, 1, 2, 3, 451, 90);
        var b = new RewardFloatPayload(7, 1, 2, 3.01, 13, 23);
        var buffer = new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        try {
            RewardFloatPayload.CODEC.encode(buffer, a);
            h.assertTrue(RewardFloatPayload.CODEC.decode(buffer).equals(a) && !buffer.isReadable(), "Reward target codec");
            var request = new com.myriad.network.NetworkSetup.SetJiarenDefensesPayload(9,150,80,42);
            com.myriad.network.NetworkSetup.SetJiarenDefensesPayload.STREAM_CODEC.encode(buffer, request);
            h.assertTrue(com.myriad.network.NetworkSetup.SetJiarenDefensesPayload.STREAM_CODEC.decode(buffer).equals(request)
                    && !buffer.isReadable(), "Defense request codec");
            var reply = new com.myriad.network.NetworkSetup.DummyReply(42,false,true,3);
            com.myriad.network.NetworkSetup.DummyReply.CODEC.encode(buffer, reply);
            h.assertTrue(com.myriad.network.NetworkSetup.DummyReply.CODEC.decode(buffer).equals(reply) && !buffer.isReadable(),
                    "Private dummy reply codec");
        } finally { buffer.release(); }
        var sum = RewardFloater.merge(a, b, 4);
        h.assertTrue(sum.gold() == 464 && sum.xp() == 113 && RewardFloater.merge(a, b, 5) == null, "Separate sums in four ticks");
        h.assertTrue(RewardFloater.merge(a, new RewardFloatPayload(8, 1, 2, 3, 13, 23), 1) == null, "Never merge co-located targets");
        try {
            var dir = java.nio.file.Files.createTempDirectory("myriad-slots-");
            var file = dir.resolve("slot.json");
            try {
                h.assertTrue("empty".equals(HudProfilesScreen.status(file)), "Missing slot disabled");
                java.nio.file.Files.writeString(file, "broken");
                h.assertTrue("broken".equals(HudProfilesScreen.status(file)), "Broken slot distinguished");
                com.myriad.client.hud.HudProfiles.save(file, com.myriad.client.hud.HudProfiles.preset(
                        com.myriad.client.hud.HudProfiles.Preset.CLASSIC));
                h.assertTrue("loaded".equals(HudProfilesScreen.status(file)), "Valid layout can be previewed");
            } finally {
                java.nio.file.Files.deleteIfExists(file);
                java.nio.file.Files.deleteIfExists(dir);
            }
        } catch (java.io.IOException e) { throw new IllegalStateException(e); }
        for (int width : List.of(82, 111, 132, 157, 190, 240)) {
            int height = -1;
            for (String seconds : List.of("120.05", "100", "99.95", "10", "9.95", "1", "0.05", "")) {
                String live = seconds.isEmpty() ? "" : Component.translatable("screen.myriad.hover.left", seconds).getString();
                var info = new SkillHoverDetails("Q", "A", "2/5", false, "Summary",
                        "Mana 60 · Cooldown 120 s → 113.5", live, List.of(), List.of(), false, "Limit", "");
                var doc = new StructuredDetailView(Minecraft.getInstance().font, width);
                doc.addSkillDetails(info, null, null);
                if (height < 0) height = doc.totalHeight();
                h.assertTrue(doc.totalHeight() == height, "Stable skill body at width " + width + " remaining " + seconds);
            }
        }
    }
}
