#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:globals.glsl>

uniform sampler2D Sampler0;

layout(location = 0) in float sphericalVertexDistance;
layout(location = 1) in float cylindricalVertexDistance;
layout(location = 2) in vec2 texCoord0;
layout(location = 3) in vec4 vertexColor;
layout(location = 4) in vec3 worldPosMod;
layout(location = 5) in float viewDistance;

layout(location = 0) out vec4 fragColor;

float hash3(vec3 p) {
    // Periodic modulo 64 so crossing 64-block camera boundaries never jumps.
    p = mod(p, 64.0);
    p = fract(p * vec3(0.1031, 0.1030, 0.0973));
    p += dot(p, p.yxz + 33.33);
    return fract((p.x + p.y) * p.z);
}

float noise3(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    vec3 u = f * f * (3.0 - 2.0 * f);
    float n000 = hash3(i + vec3(0.0, 0.0, 0.0));
    float n100 = hash3(i + vec3(1.0, 0.0, 0.0));
    float n010 = hash3(i + vec3(0.0, 1.0, 0.0));
    float n110 = hash3(i + vec3(1.0, 1.0, 0.0));
    float n001 = hash3(i + vec3(0.0, 0.0, 1.0));
    float n101 = hash3(i + vec3(1.0, 0.0, 1.0));
    float n011 = hash3(i + vec3(0.0, 1.0, 1.0));
    float n111 = hash3(i + vec3(1.0, 1.0, 1.0));
    float nx00 = mix(n000, n100, u.x);
    float nx10 = mix(n010, n110, u.x);
    float nx01 = mix(n001, n101, u.x);
    float nx11 = mix(n011, n111, u.x);
    return mix(mix(nx00, nx10, u.y), mix(nx01, nx11, u.y), u.z);
}

vec3 blackbody(float t) {
    t = clamp(t, 0.0, 1.0);
    vec3 c0 = vec3(0.24, 0.03, 0.02); // charred crimson daylight anchor
    vec3 c1 = vec3(0.76, 0.12, 0.04); // deep vermilion
    vec3 c2 = vec3(0.98, 0.42, 0.06); // roaring orange
    vec3 c3 = vec3(1.00, 0.80, 0.28); // molten furnace gold
    vec3 c4 = vec3(1.00, 0.99, 0.94); // white-hot core
    if (t < 0.25) return mix(c0, c1, t / 0.25);
    if (t < 0.55) return mix(c1, c2, (t - 0.25) / 0.30);
    if (t < 0.82) return mix(c2, c3, (t - 0.55) / 0.27);
    return mix(c3, c4, (t - 0.82) / 0.18);
}

void main() {
    vec4 tex = texture(Sampler0, texCoord0);
    float rawAlpha = tex.a * vertexColor.a * ColorModulator.a;
    if (rawAlpha < 0.008) {
        discard;
    }

    float sec = GameTime * 1200.0;
    float detailFade = 1.0 - smoothstep(20.0, 48.0, viewDistance);

    // Rising convection turbulence locked to world space (continuous across multi-segment meshes).
    vec3 p1 = worldPosMod * vec3(2.0, 2.0, 2.0) - vec3(0.0, sec * 3.2, 0.0);
    float n1 = noise3(p1);
    vec3 p2 = worldPosMod * vec3(4.0, 4.0, 4.0) - vec3(0.0, sec * 6.0, 0.0) + vec3(n1 * 1.4, 0.0, -n1 * 1.1);
    float n2 = noise3(p2);
    float ridge = 1.0 - abs(n2 * 2.0 - 1.0);
    ridge *= ridge;

    float turb = (n1 * 0.55 + n2 * 0.45) - 0.5;
    float texHeat = dot(tex.rgb, vec3(0.32, 0.54, 0.14));

    // Subtle organic fringe dance on feathered flame tips without shrinking core silhouette.
    float fringeMask = (1.0 - smoothstep(0.18, 0.62, tex.a)) * detailFade;
    float liveAlpha = clamp(rawAlpha + (turb * 0.16 + (ridge - 0.5) * 0.10) * fringeMask, 0.0, 1.0);
    if (liveAlpha < 0.008) {
        discard;
    }

    // Inject crisp internal plasma veins and incandescent core brilliance while keeping dark outer contrast.
    float bodyMask = smoothstep(0.10, 0.65, tex.a) * detailFade;
    float veinBoost = (ridge * 0.24 + turb * 0.14) * bodyMask * smoothstep(0.16, 0.85, texHeat);
    float liveHeat = clamp(texHeat + veinBoost, 0.0, 1.0);

    vec3 tintedTex = tex.rgb * vertexColor.rgb * ColorModulator.rgb;
    vec3 furnaceRamp = blackbody(liveHeat) * vertexColor.rgb * ColorModulator.rgb;
    // Blend authored HD texture color with dynamic blackbody veins so hot filaments gleam smoothly.
    vec3 rgb = mix(tintedTex, furnaceRamp, 0.34 * bodyMask);

    // Incandescent core pop for white-gold ridges and blade leading edges (restrained to prevent whiteout).
    float coreGlow = smoothstep(0.68, 0.96, liveHeat) * (0.14 + 0.14 * ridge * detailFade);
    rgb = clamp(rgb + vec3(1.0, 0.93, 0.72) * coreGlow, 0.0, 1.0);

    vec4 color = vec4(rgb, liveAlpha);
    fragColor = apply_fog(color, sphericalVertexDistance, cylindricalVertexDistance,
        FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, FogColor);
}
