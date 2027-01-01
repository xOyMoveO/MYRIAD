#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>
#include <minecraft:sample_lightmap.glsl>
#include <minecraft:globals.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
layout(location = 2) in vec4 Color;
layout(location = 3) in ivec2 UV2;

uniform sampler2D Sampler2;

layout(location = 0) out float sphericalVertexDistance;
layout(location = 1) out float cylindricalVertexDistance;
layout(location = 2) out vec2 texCoord0;
layout(location = 3) out vec4 vertexColor;
layout(location = 4) out vec3 worldPosMod;
layout(location = 5) out float viewDistance;

layout(location = 6) out vec3 groundCell;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);

    sphericalVertexDistance = fog_spherical_distance(Position);
    cylindricalVertexDistance = fog_cylindrical_distance(Position);
    texCoord0 = UV0;
    ivec2 grid = UV2 >> 8;
    groundCell = vec3(vec2(grid & 63) / 16.0 - 1.0625, grid.y > 64 ? 3.0 : (grid.x == 0 ? 0.0 : (grid.x > 64 ? 2.0 : 1.0)));
    vertexColor = Color * sample_lightmap(Sampler2, UV2 & 255);

    // Modulo-64 world coordinates stay high-precision anywhere in the world and lock turbulence to world space.
    ivec3 camMod = CameraBlockPos - (CameraBlockPos / 64) * 64;
    // 26.3 GlobalSettingsUniform writes CameraOffset = floor(camera) - camera.
    // Position is already camera-relative. Recover the world point once.
    worldPosMod = vec3(camMod) - CameraOffset + Position;
    viewDistance = length(Position);
}
