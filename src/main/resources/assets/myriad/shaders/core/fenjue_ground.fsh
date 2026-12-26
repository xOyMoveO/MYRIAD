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

float hash2(vec2 p) {
    p = mod(p, 64.0);
    vec3 p3 = fract(vec3(p.xyx) * vec3(0.1031, 0.1030, 0.0973));
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

float noise2(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);
    float a = hash2(i + vec2(0.0, 0.0));
    float b = hash2(i + vec2(1.0, 0.0));
    float c = hash2(i + vec2(0.0, 1.0));
    float d = hash2(i + vec2(1.0, 1.0));
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

float ridged2(vec2 p) {
    float n1 = noise2(p);
    float r1 = 1.0 - abs(n1 * 2.0 - 1.0);
    float n2 = noise2(p * 2.0 + vec2(n1 * 1.6, -n1 * 1.3));
    float r2 = 1.0 - abs(n2 * 2.0 - 1.0);
    return r1 * r1 * 0.58 + r2 * r2 * 0.42;
}

vec3 moltenRamp(float t) {
    t = clamp(t, 0.0, 1.0);
    vec3 c0 = vec3(0.22, 0.03, 0.02); // dark basalt-crimson contrast edge
    vec3 c1 = vec3(0.74, 0.12, 0.04); // deep magma crimson
    vec3 c2 = vec3(0.98, 0.44, 0.07); // molten vermilion orange
    vec3 c3 = vec3(1.00, 0.82, 0.30); // liquid furnace gold
    vec3 c4 = vec3(1.00, 0.99, 0.92); // white-hot crack core
    if (t < 0.25) return mix(c0, c1, t / 0.25);
    if (t < 0.55) return mix(c1, c2, (t - 0.25) / 0.30);
    if (t < 0.82) return mix(c2, c3, (t - 0.55) / 0.27);
    return mix(c3, c4, (t - 0.82) / 0.18);
}

layout(location = 6) in vec3 groundCell;

void main() {
    // The fracture network stays fixed to the blocks. Only heat moves through it.
    vec2 xz = (floor(worldPosMod.xz * 16.0) + 0.5) / 16.0;
    float sec = GameTime * 1200.0;
    float grain = noise2(floor(xz * 16.0));
    float rock = noise2(xz * 2.0);
    float seam = ridged2(xz + vec2(rock, -rock) * 0.36);
    float pulse = 0.5 + 0.5 * sin(4.0 * sec + rock * 8.0 + seam * 2.0);
    float aa = clamp(fwidth(seam), 0.025, 0.19);
    float cracks = smoothstep(0.66-aa, 0.74+aa, seam + 0.09*(grain-0.5));
    float alpha = vertexColor.a * ColorModulator.a;
    vec3 rgb;
    if (groundCell.z < 0.5) {
        // Route and aim lines retain their gameplay colours, with broken coal edges.
        rgb = vertexColor.rgb * (0.75 + 0.24 * grain) + vec3(0.22,0.12,0.03)*cracks;
        alpha *= 0.56 + 0.44 * smoothstep(0.17,0.72,rock+0.18*grain);
    } else {
        float r = length(groundCell.xy)*1.14;
        float feather = clamp(fwidth(r),0.012,0.09);
        float uneven = (rock-0.5)*0.052 + (grain-0.5)*0.013;
        float rim = 1.0-smoothstep(0.006,0.025+feather,abs(r-0.976+uneven));
        float inside = 1.0-smoothstep(0.92,1.0+feather,r);
        bool ring = groundCell.z > 1.5 && groundCell.z < 2.5;
        float bed = inside * (ring ? smoothstep(0.69,0.95,r) : 1.0);
        if (bed + rim < 0.002) discard;
        vec4 tex = texelFetch(Sampler0,ivec2(texCoord0*vec2(textureSize(Sampler0,0))),0);
        float heat = tex.a*(0.26+0.43*tex.g) + 0.18*pulse;
        // Moving gold glints are confined to the existing fissures and preserve the telegraph outline.
        float wave = 0.5 + 0.5*cos(22.0*r - sec*6.0 + rock*3.0);
        float glint = step(0.86,wave)*step(0.45,grain)*cracks;
        float lava = cracks*(0.76 + 0.24*heat);
        float edge = rim*(0.42+0.36*grain+0.22*pulse);
        float hot = max(lava,edge);
        vec3 crust = vec3(0.19,0.066,0.039) * vertexColor.rgb;
        vec3 coal = moltenRamp(floor((0.24+0.58*hot+0.10*heat)*8.0)/8.0);
        rgb = mix(crust,coal,smoothstep(0.12,0.51,hot+heat*0.32));
        rgb *= mix(vertexColor.rgb,vec3(1.0),0.80*hot);
        if (groundCell.z > 2.5) {
            // Diffuse footprint under each flame, broken by individual stone texels.
            float d = max(0.0,r+0.18*(rock-0.5)+0.08*(grain-0.5));
            float root = 1.0-smoothstep(0.02,0.64,d);
            rgb = mix(vec3(0.24,0.075,0.025),vec3(1.0,0.35+0.31*root,0.065),root+0.19*cracks);
            alpha *= (1.0-smoothstep(0.18,1.02,d))*(0.36+0.53*root+0.10*pulse);
        } else {
            rgb = mix(rgb,vec3(1.0,0.87,0.40),0.83*glint);
            alpha *= max(edge,bed*clamp(0.18+0.40*heat+lava,0.0,1.0));
        }
    }
    if (alpha < 0.008) discard;
    fragColor = apply_fog(vec4(rgb*ColorModulator.rgb,alpha), sphericalVertexDistance, cylindricalVertexDistance,
        FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, FogColor);
}
