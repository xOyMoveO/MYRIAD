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

// Fetch exactly one texel so ambient lighting never blurs neighbouring palette steps.
void main() {
    ivec2 texel = ivec2(texCoord0 * vec2(textureSize(Sampler0, 0)));
    vec4 fire = texelFetch(Sampler0, texel, 0);
    float alpha = fire.a * vertexColor.a * ColorModulator.a;
    if (alpha < 0.008) discard;
    // Hot centres remain legible in shade. The outside copper pixels follow local light.
    float hot = step(0.73, fire.g) * 0.32;
    vec3 rgb = fire.rgb * mix(vertexColor.rgb, vec3(1.0), hot) * ColorModulator.rgb;
    fragColor = apply_fog(vec4(rgb, alpha), sphericalVertexDistance, cylindricalVertexDistance,
        FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, FogColor);
}
