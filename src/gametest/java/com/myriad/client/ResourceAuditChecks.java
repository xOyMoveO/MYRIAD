package com.myriad.client;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.sounds.JOrbisAudioStream;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;

/** Objective live-client GPU atlas, baked VFX mesh, and audio decode/memory telemetry. */
public final class ResourceAuditChecks {
    private static int phase; // 0=wait initial load, 1=wait timed reload, 2=done
    private static long reloadStartNs;
    private static CompletableFuture<Void> reloadFuture;
    private static Map<String, Object> pendingReport;

    private ResourceAuditChecks() {}

    public static void verify(ClientAssertions h) {
        var mc = Minecraft.getInstance();
        var vfxStats = measureVfxMeshes(mc.getResourceManager());
        h.assertTrue(((Number) vfxStats.get("totalQuads")).intValue() > 0, "Baked VFX meshes loaded");
        int[] atlasCount = {0};
        mc.getAtlasManager().forEach((id, atlas) -> atlasCount[0]++);
        h.assertTrue(atlasCount[0] >= 4, "AtlasManager exposes core texture atlases");
    }

    /** Defer full GPU-atlas + audio-decode + reload measurement until initial LoadingOverlay completes. */
    static boolean startFull(Minecraft client) {
        boolean full = Boolean.getBoolean("myriad.resourceAuditFull")
                || "1".equals(System.getenv("MYRIAD_RESOURCE_AUDIT_FULL"));
        if (!full) return false;
        phase = 0;
        ClientTickEvents.END_CLIENT_TICK.register(ResourceAuditChecks::onTick);
        return true;
    }

    private static void onTick(Minecraft mc) {
        if (phase == 0) {
            if (mc.gui.overlay() != null) return;
            pendingReport = collectSnapshot(mc, true);
            reloadStartNs = System.nanoTime();
            reloadFuture = mc.reloadResourcePacks();
            phase = 1;
        } else if (phase == 1) {
            if (!reloadFuture.isDone() || mc.gui.overlay() != null) return;
            double reloadMs = (System.nanoTime() - reloadStartNs) / 1_000_000.0;
            pendingReport.put("warmResourceReloadMs", round2(reloadMs));
            writeReport(pendingReport);
            phase = 2;
            mc.stop();
        }
    }

    private static Map<String, Object> collectSnapshot(Minecraft mc, boolean includeAudio) {
        var atlases = new TreeMap<String, Map<String, Object>>();
        long[] totalAtlasVram = {0L};
        mc.getAtlasManager().forEach((id, atlas) -> {
            var entry = measureAtlas(atlas);
            if (entry != null) {
                atlases.put(id.toString(), entry);
                totalAtlasVram[0] += ((Number) entry.get("vramBytes")).longValue();
            }
        });

        var soundCache = new LinkedHashMap<String, Object>();
        int[] cachedCount = {0};
        long[] cachedPcm = {0L};
        mc.getSoundManager().getSoundCacheDebugStats((id, bytes, fmt) -> {
            cachedCount[0]++;
            cachedPcm[0] += bytes;
        });
        soundCache.put("cachedBuffers", cachedCount[0]);
        soundCache.put("cachedPcmBytes", cachedPcm[0]);

        var vfxStats = measureVfxMeshes(mc.getResourceManager());
        var report = new LinkedHashMap<String, Object>();
        report.put("totalAtlasVramBytes", totalAtlasVram[0]);
        report.put("totalAtlasVramMiB", round2(totalAtlasVram[0] / (1024.0 * 1024.0)));
        report.put("atlases", atlases);
        report.put("vfxMeshes", vfxStats);
        report.put("liveSoundCache", soundCache);
        if (includeAudio) {
            report.put("audioDecode", benchmarkAudioDecode(mc.getResourceManager()));
        }
        return report;
    }

    private static void writeReport(Map<String, Object> report) {
        String outProp = System.getenv("MYRIAD_RESOURCE_AUDIT_OUT");
        if (outProp == null || outProp.isBlank()) {
            outProp = System.getProperty("myriad.resourceAuditOut", "../build/reports/resource-audit.json");
        }
        var outPath = Path.of(outProp).toAbsolutePath();
        try {
            Files.createDirectories(outPath.getParent());
            Files.writeString(outPath, new GsonBuilder().setPrettyPrinting().create().toJson(report));
        } catch (IOException error) {
            throw new IllegalStateException("Cannot write resource audit report: " + outPath, error);
        }
        @SuppressWarnings("unchecked")
        var atlases = (Map<String, Map<String, Object>>) report.get("atlases");
        @SuppressWarnings("unchecked")
        var vfx = (Map<String, Object>) report.get("vfxMeshes");
        System.out.println("[MYRIAD-RESOURCE-AUDIT] totalAtlasVRAM=" + report.get("totalAtlasVramMiB") + " MiB"
                + " items=" + atlasBrief(atlases.get("minecraft:items"))
                + " particles=" + atlasBrief(atlases.get("minecraft:particles"))
                + " gui=" + atlasBrief(atlases.get("minecraft:gui"))
                + " blocks=" + atlasBrief(atlases.get("minecraft:blocks"))
                + " vfxQuads=" + vfx.get("totalQuads")
                + " warmReloadMs=" + report.get("warmResourceReloadMs")
                + " report=" + outPath);
    }

    private static String atlasBrief(Map<String, Object> m) {
        if (m == null) return "n/a";
        return m.get("width") + "x" + m.get("height") + "x" + m.get("mipLevels")
                + "(" + m.get("vramMiB") + "MiB)";
    }

    private static Map<String, Object> measureAtlas(TextureAtlas atlas) {
        com.mojang.renderpearl.api.textures.GpuTexture tex;
        try {
            tex = atlas.getTexture();
        } catch (IllegalStateException notInitializedYet) {
            return null;
        }
        int w = tex.getWidth(0);
        int h = tex.getHeight(0);
        int mips = tex.getMipLevels();
        int bpp = tex.getFormat().blockSize();
        long vram = 0L;
        for (int m = 0; m < mips; m++) {
            vram += (long) tex.getWidth(m) * tex.getHeight(m) * bpp;
        }
        var out = new LinkedHashMap<String, Object>();
        out.put("location", atlas.location().toString());
        out.put("width", w);
        out.put("height", h);
        out.put("mipLevels", mips);
        out.put("format", tex.getFormat().name());
        out.put("bytesPerPixel", bpp);
        out.put("vramBytes", vram);
        out.put("vramMiB", round2(vram / (1024.0 * 1024.0)));
        return out;
    }

    private static Map<String, Object> measureVfxMeshes(ResourceManager rm) {
        var files = rm.listResources("vfx", id -> id.getNamespace().equals("myriad") && id.getPath().endsWith(".json"));
        int meshCount = 0;
        int totalQuads = 0;
        int totalParts = 0;
        long totalBytes = 0;
        long t0 = System.nanoTime();
        var byFile = new TreeMap<String, Integer>();
        for (var entry : files.entrySet()) {
            try (var in = entry.getValue().open()) {
                byte[] raw = in.readAllBytes();
                totalBytes += raw.length;
                JsonObject root = JsonParser.parseString(new String(raw, StandardCharsets.UTF_8)).getAsJsonObject();
                JsonObject meshes = root.getAsJsonObject("meshes");
                if (meshes == null) continue;
                int fq = 0;
                for (var me : meshes.entrySet()) {
                    JsonObject mesh = me.getValue().getAsJsonObject();
                    meshCount++;
                    totalParts += mesh.has("parts") ? mesh.get("parts").getAsInt() : 0;
                    int q = mesh.has("faces") ? mesh.getAsJsonArray("faces").size() : 0;
                    fq += q;
                    totalQuads += q;
                }
                byFile.put(entry.getKey().getPath(), fq);
            } catch (IOException error) {
                throw new IllegalStateException("Failed reading VFX mesh " + entry.getKey(), error);
            }
        }
        double parseMs = (System.nanoTime() - t0) / 1_000_000.0;
        var out = new LinkedHashMap<String, Object>();
        out.put("files", files.size());
        out.put("meshes", meshCount);
        out.put("parts", totalParts);
        out.put("totalQuads", totalQuads);
        out.put("rawJsonBytes", totalBytes);
        out.put("parseMs", round2(parseMs));
        out.put("quadsByFile", byFile);
        return out;
    }

    private static Map<String, Object> benchmarkAudioDecode(ResourceManager rm) {
        var streamSet = new LinkedHashSet<String>();
        var staticSet = new LinkedHashSet<String>();
        var soundsJsonId = Identifier.fromNamespaceAndPath("myriad", "sounds.json");
        var resOpt = rm.getResource(soundsJsonId);
        if (resOpt.isPresent()) {
            try (var reader = new InputStreamReader(resOpt.get().open(), StandardCharsets.UTF_8)) {
                JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
                for (var ev : root.entrySet()) {
                    var arr = ev.getValue().getAsJsonObject().getAsJsonArray("sounds");
                    if (arr == null) continue;
                    for (var el : arr) {
                        String name;
                        boolean stream = false;
                        if (el.isJsonPrimitive()) {
                            name = el.getAsString();
                        } else {
                            var obj = el.getAsJsonObject();
                            name = obj.get("name").getAsString();
                            stream = obj.has("stream") && obj.get("stream").getAsBoolean();
                        }
                        if (!name.startsWith("myriad:")) continue;
                        String rel = name.substring("myriad:".length());
                        if (stream) streamSet.add(rel);
                        else staticSet.add(rel);
                    }
                }
            } catch (IOException error) {
                throw new IllegalStateException("Failed reading sounds.json", error);
            }
        }
        streamSet.removeAll(staticSet);

        int warm = 0;
        for (String rel : staticSet) {
            if (warm++ >= 5) break;
            decodeFull(rm, rel);
        }

        double[] staticTimes = new double[staticSet.size()];
        long totalStaticPcm = 0L;
        double totalStaticMs = 0.0;
        var slowest = new ArrayList<Map<String, Object>>();
        var pcmByCat = new TreeMap<String, Long>();
        int idx = 0;
        for (String rel : staticSet) {
            long[] out = decodeFull(rm, rel);
            double ms = out[0] / 1_000_000.0;
            long pcm = out[1];
            staticTimes[idx++] = ms;
            totalStaticMs += ms;
            totalStaticPcm += pcm;
            String cat = rel.contains("/") ? rel.substring(0, rel.indexOf('/')) : "(root)";
            pcmByCat.merge(cat, pcm, Long::sum);
            if (ms >= 5.0 || pcm >= 400_000L) {
                var row = new LinkedHashMap<String, Object>();
                row.put("sound", rel);
                row.put("decodeMs", round2(ms));
                row.put("pcmBytes", pcm);
                slowest.add(row);
            }
        }
        Arrays.sort(staticTimes);
        slowest.sort((a, b) -> Double.compare(((Number) b.get("decodeMs")).doubleValue(), ((Number) a.get("decodeMs")).doubleValue()));

        double[] streamOpenTimes = new double[streamSet.size()];
        double totalStreamOpenMs = 0.0;
        int sidx = 0;
        for (String rel : streamSet) {
            long ns = decodeFirstChunk(rm, rel);
            double ms = ns / 1_000_000.0;
            streamOpenTimes[sidx++] = ms;
            totalStreamOpenMs += ms;
        }
        Arrays.sort(streamOpenTimes);

        var out = new LinkedHashMap<String, Object>();
        out.put("staticCount", staticSet.size());
        out.put("streamCount", streamSet.size());
        out.put("staticTotalDecodeMs", round2(totalStaticMs));
        out.put("staticP50Ms", round2(percentile(staticTimes, 0.50)));
        out.put("staticP95Ms", round2(percentile(staticTimes, 0.95)));
        out.put("staticMaxMs", round2(staticTimes.length == 0 ? 0 : staticTimes[staticTimes.length - 1]));
        out.put("staticTotalPcmBytes", totalStaticPcm);
        out.put("staticTotalPcmMiB", round2(totalStaticPcm / (1024.0 * 1024.0)));
        out.put("staticPcmByCategory", pcmByCat);
        out.put("streamFirstChunkTotalMs", round2(totalStreamOpenMs));
        out.put("streamFirstChunkP50Ms", round2(percentile(streamOpenTimes, 0.50)));
        out.put("streamFirstChunkMaxMs", round2(streamOpenTimes.length == 0 ? 0 : streamOpenTimes[streamOpenTimes.length - 1]));
        out.put("slowestOrLargestStatic", slowest.subList(0, Math.min(15, slowest.size())));
        return out;
    }

    private static long[] decodeFull(ResourceManager rm, String rel) {
        var id = Identifier.fromNamespaceAndPath("myriad", "sounds/" + rel + ".ogg");
        var res = rm.getResource(id).orElseThrow(() -> new IllegalStateException("Missing sound: " + id));
        long t0 = System.nanoTime();
        try (var in = res.open(); var ogg = new JOrbisAudioStream(in)) {
            var buf = ogg.readAll();
            return new long[]{System.nanoTime() - t0, buf.remaining()};
        } catch (IOException error) {
            throw new IllegalStateException("Failed decoding " + id, error);
        }
    }

    private static long decodeFirstChunk(ResourceManager rm, String rel) {
        var id = Identifier.fromNamespaceAndPath("myriad", "sounds/" + rel + ".ogg");
        var res = rm.getResource(id).orElseThrow(() -> new IllegalStateException("Missing sound: " + id));
        long t0 = System.nanoTime();
        try (var in = res.open(); var ogg = new JOrbisAudioStream(in)) {
            ogg.read(16384);
            return System.nanoTime() - t0;
        } catch (IOException error) {
            throw new IllegalStateException("Failed opening stream " + id, error);
        }
    }

    private static double percentile(double[] sorted, double p) {
        if (sorted.length == 0) return 0.0;
        int i = Math.min(sorted.length - 1, Math.max(0, (int) Math.ceil(sorted.length * p) - 1));
        return sorted[i];
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
