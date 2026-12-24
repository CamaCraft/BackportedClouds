#version 150

// Vanilla's position_tex_color_normal (the cloud shader of 1.20.1) with the distance the clouds of 1.21.6 and later
// fade by: the straight-line distance from the camera (not the fog shape's).

in vec3 Position;
in vec2 UV0;
in vec4 Color;
in vec3 Normal;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform mat3 IViewRotMat;
uniform vec4 PlanetBelow;
uniform float PlanetGround;

out vec2 texCoord0;
out float vertexDistance;
out vec3 cloudRel;
out float cloudTurn;
out vec4 vertexColor;
out vec4 normal;

// VS Genesis' planet below drawn as the ground: past its edge the cloud layer bends down round the planet, tighter with the
// height (PlanetGround: 0 near the ground, flat, 1 high up). rel: from the camera, in the world's axes. turn: how far round
// the bend, 1 a quarter turn (straight down the planet's side). Backported Clouds 1.0.12; Camafy's storm clouds carry a copy.
vec3 planet_wrap(vec3 rel, vec4 planet, float ground, out float turn) {
    turn = 0.0;
    if (ground <= 0.0 || planet.w <= 0.0) {
        return rel;
    }
    float tight = min(300.0, planet.w * 0.25), off = min(40.0, planet.w * 0.03);
    float radius = tight / clamp(ground, 0.02, 1.0);
    vec2 d = rel.xz - planet.xz;
    float start = planet.w + off - tight;
    vec2 over = max(abs(d) - start, 0.0);
    vec2 angle = min(over / radius, 1.5707963);
    vec2 drop = radius * (1.0 - cos(angle)) + max(over - radius * 1.5707963, 0.0);
    d = sign(d) * (min(abs(d), start) + radius * sin(angle));
    turn = max(over.x, over.y) / (radius * 1.5707963);
    // the deeper of the two sides, not their sum: every side folds along a straight line and two meet in a sharp corner, as
    // the planet's do (added up, a corner sank twice as far and its outline was round)
    return vec3(planet.x + d.x, rel.y - max(drop.x, drop.y), planet.z + d.y);
}

void main() {
    vec4 viewPos = ModelViewMat * vec4(Position, 1.0);
    cloudRel = planet_wrap(IViewRotMat * viewPos.xyz, PlanetBelow, PlanetGround, cloudTurn);
    if (PlanetGround > 0.0) {
        // back into the view: the inverse of a turn is its transpose
        viewPos.xyz = transpose(IViewRotMat) * cloudRel;
    }
    gl_Position = ProjMat * viewPos;

    texCoord0 = UV0;
    vertexDistance = length(viewPos.xyz);
    vertexColor = Color;
    normal = ProjMat * ModelViewMat * vec4(Normal, 0.0);
}
