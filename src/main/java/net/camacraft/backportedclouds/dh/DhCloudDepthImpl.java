package net.camacraft.backportedclouds.dh;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.methods.events.DhApiEventRegister;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeRenderEvent;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiCancelableEventParam;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiRenderParam;
import com.seibel.distanthorizons.api.objects.DhApiResult;
import com.seibel.distanthorizons.api.objects.math.DhApiMat4f;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryStack;
import org.slf4j.Logger;

import java.nio.FloatBuffer;

/**
 * The Distant Horizons half of {@link DhCloudDepth}: only loaded when DH is. Before the clouds, one full-screen pass
 * reads DH's LOD depth texture, takes each LOD pixel back into view space with DH's projection, projects it with the
 * clouds' projection and writes that depth where it is nearer than what the depth buffer holds (colour untouched).
 * The depth buffer is saved first and put back after the clouds.
 */
final class DhCloudDepthImpl {
    private static final Logger LOGGER = LogUtils.getLogger();

    static volatile String lastPass = "none";

    /** DH's projection this frame, inverted; set by DH's before-render event on the render thread. */
    private static final Matrix4f DH_INVERSE_PROJECTION = new Matrix4f();
    private static boolean dhRendered;

    private static boolean failed;
    private static int program, vao;
    private static int uDepth, uInverse, uProjection, uScreen, uEmpty, uZeroToOne, uTurn, uPlanet, uGround;
    private static TextureTarget backup;
    private static boolean restore;

    /**
     * The clouds' own target (1.0.10): a framebuffer holding the game's colour texture and a depth texture of ours. The
     * game's depth is copied into it, the LODs' depth is written over that, and the clouds are drawn into it: their colour
     * lands in the game's picture, and the game's depth buffer is never touched, so nothing has to be put back after the
     * clouds. Before, the game's depth was copied out, written over and copied back: two full-screen copies and eight
     * framebuffer binds a frame, 1.1% of the render thread in a profile of 2026-11-30 (now one copy and four binds).
     * {@code -Dbackportedclouds.cloudDepthTarget=false} for the way before; a framebuffer the driver calls incomplete
     * falls back to it for the session.
     */
    private static final boolean OWN_TARGET = !"false".equalsIgnoreCase(System.getProperty("backportedclouds.cloudDepthTarget"));
    private static int cloudFbo;
    private static int fboColour = -1, fboDepth = -1;
    private static boolean fboStencil;
    private static boolean ownTargetFailed;
    /** The clouds of this frame go into {@link #cloudFbo}: the game's target is bound again after them. */
    private static boolean intoOwn;

    private DhCloudDepthImpl() {}

    static void init() {
        DhApiEventRegister.on(DhApiBeforeRenderEvent.class, new DhApiBeforeRenderEvent() {
            @Override
            public void beforeRender(DhApiCancelableEventParam<DhApiRenderParam> event) {
                if (event.value == null) return;
                if (toJoml(event.value.dhProjectionMatrix, DH_INVERSE_PROJECTION) && DH_INVERSE_PROJECTION.determinant() != 0) {
                    DH_INVERSE_PROJECTION.invert();
                    dhRendered = true;
                }
            }
        });
    }

    /**
     * DH's matrix into JOML. DhApiMat4f names its fields row first (m01 is row 0, column 1); a perspective
     * projection's -1 (or +1) sits at row 3, column 2, which tells the two layouts apart if that ever changes.
     */
    private static boolean toJoml(DhApiMat4f m, Matrix4f out) {
        if (m == null) return false;
        boolean rowFirst = Math.abs(Math.abs(m.m32) - 1.0f) < 1e-3f || Math.abs(m.m23) < 1e-3f;
        if (rowFirst) {
            out.set(m.m00, m.m10, m.m20, m.m30, m.m01, m.m11, m.m21, m.m31,
                    m.m02, m.m12, m.m22, m.m32, m.m03, m.m13, m.m23, m.m33);
        } else {
            out.set(m.m00, m.m01, m.m02, m.m03, m.m10, m.m11, m.m12, m.m13,
                    m.m20, m.m21, m.m22, m.m23, m.m30, m.m31, m.m32, m.m33);
        }
        return true;
    }

    /** The framebuffer bound as the clouds were about to be drawn, against the main target's (the harness reads it). */
    static String lastBinding() {
        int bound = boundFbo, main = mainFbo, clouds = cloudsFbo;
        if (bound == Integer.MIN_VALUE) return "none";
        if (bound == Integer.MAX_VALUE) return "unreadable";
        return "fbo=" + bound + " main=" + main + " clouds=" + (clouds < 0 ? "none" : clouds)
                + (bound == main ? " (main)" : clouds >= 0 && bound == clouds ? " (clouds target)" : " (NEITHER)");
    }

    /** What {@link #noteBinding} read (1.0.10: kept as numbers, the line is made only when the harness asks). */
    private static volatile int boundFbo = Integer.MIN_VALUE, mainFbo, cloudsFbo = -1;
    private static boolean reboundSaid;

    /**
     * Before the clouds: the game's own target bound, where vanilla expects it. With Distant Horizons the window's
     * framebuffer (0) was bound here instead (left by DH's passes earlier in the frame, with Fabulous graphics'
     * targets still alive after DH switched that setting off), so the clouds were drawn into the window and
     * overwritten when the game's target was blitted to it: no clouds at all with DH. Vanilla binds the clouds
     * target itself under Fabulous graphics; otherwise it assumes the main target is still bound.
     */
    static void ensureTarget() {
        Minecraft mc = Minecraft.getInstance();
        RenderTarget main = mc.getMainRenderTarget();
        RenderTarget clouds = mc.levelRenderer.getCloudsTarget();
        RenderTarget expected = Minecraft.useShaderTransparency() && clouds != null ? clouds : main;
        int bound = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        if (bound == expected.frameBufferId) return;
        expected.bindWrite(true);
        if (!reboundSaid) {
            reboundSaid = true;
            LOGGER.info("Backported Clouds: framebuffer {} was bound before the clouds with Distant Horizons (the game's is {}); the clouds are drawn into the game's from now on",
                    bound, expected.frameBufferId);
        }
    }

    /** Just before the clouds, with or without the depth pass: which framebuffer the clouds will be drawn into. */
    static void noteBinding() {
        try {
            RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
            RenderTarget clouds = Minecraft.getInstance().levelRenderer.getCloudsTarget();
            mainFbo = main.frameBufferId;
            cloudsFbo = clouds == null ? -1 : clouds.frameBufferId;
            boundFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        } catch (RuntimeException e) {
            boundFbo = Integer.MAX_VALUE;
        }
    }

    static void beforeClouds(Matrix4f cloudProjection) {
        restore = false;
        intoOwn = false;
        if (failed) {
            lastPass = "failed";
            return;
        }
        if (!dhRendered) {
            lastPass = "no-lods";
            return;
        }
        int depthTexture;
        try {
            DhApiResult<Integer> texture = DhApi.Delayed.renderProxy == null ? null : DhApi.Delayed.renderProxy.getDhDepthTextureId();
            depthTexture = texture != null && texture.success && texture.payload != null ? texture.payload : 0;
        } catch (RuntimeException | LinkageError e) {
            depthTexture = 0;
        }
        if (depthTexture <= 0) {
            lastPass = "no-texture";
            return;
        }
        try {
            // errors left by earlier drawing aren't this pass's
            for (int i = 0; i < 16 && GL11.glGetError() != GL11.GL_NO_ERROR; i++) ;
            if (program == 0) compile();
            RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
            // The main target is saved and put back; Fabulous graphics draw the clouds into a target of their own
            // (cleared each frame), which keeps the LOD depth harmlessly.
            boolean mainBound = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING) == main.frameBufferId;
            if (mainBound) {
                if (backup == null || backup.width != main.width || backup.height != main.height) {
                    if (backup != null) backup.destroyBuffers();
                    backup = new TextureTarget(main.width, main.height, true, Minecraft.ON_OSX);
                }
                if (main.isStencilEnabled() && !backup.isStencilEnabled()) backup.enableStencil();
                if (OWN_TARGET && !ownTargetFailed && bindOwnTarget(main)) {
                    intoOwn = true;
                } else {
                    restore = true;
                    backup.copyDepthFrom(main);
                    main.bindWrite(true);
                }
            }
            draw(depthTexture, cloudProjection, main.width, main.height);
            int error = GL11.glGetError();
            if (error != GL11.GL_NO_ERROR) {
                throw new IllegalStateException("GL error " + error + " in the LOD depth pass");
            }
            lastPass = "written";
        } catch (RuntimeException e) {
            failed = true;
            lastPass = "failed";
            LOGGER.error("Backported Clouds: hiding clouds behind Distant Horizons LODs failed; off for this session", e);
            afterClouds();
        }
    }

    static void afterClouds() {
        dhRendered = false;
        if (intoOwn) {
            intoOwn = false;
            Minecraft.getInstance().getMainRenderTarget().bindWrite(true);
            return;
        }
        if (!restore) return;
        restore = false;
        RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
        main.copyDepthFrom(backup);
        main.bindWrite(true);
    }

    /**
     * The game's depth copied into {@link #cloudFbo}, which is left bound (read and draw) with the game's colour texture and
     * {@link #backup}'s depth texture attached; false (the game's target bound again) when it can't be. The attachments are
     * set again every frame by name: a target the game made again (a resize) may reuse its texture names, and a name
     * attached once would keep the deleted texture.
     */
    private static boolean bindOwnTarget(RenderTarget main) {
        int colour = main.getColorTextureId(), depth = backup.getDepthTextureId();
        boolean stencil = backup.isStencilEnabled();
        if (colour <= 0 || depth <= 0) return false;
        if (cloudFbo == 0) cloudFbo = GlStateManager.glGenFramebuffers();
        GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.frameBufferId);
        GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, cloudFbo);
        boolean changed = colour != fboColour || depth != fboDepth || stencil != fboStencil;
        if (changed && fboDepth > 0) {
            // the other attachment point of a depth texture that gained or lost its stencil
            GlStateManager._glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, 0, 0);
            GlStateManager._glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_DEPTH_STENCIL_ATTACHMENT, GL11.GL_TEXTURE_2D, 0, 0);
        }
        GlStateManager._glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, colour, 0);
        GlStateManager._glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, stencil ? GL30.GL_DEPTH_STENCIL_ATTACHMENT : GL30.GL_DEPTH_ATTACHMENT,
                GL11.GL_TEXTURE_2D, depth, 0);
        if (changed) {
            int status = GL30.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER);
            if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
                ownTargetFailed = true;
                LOGGER.warn("Backported Clouds: the clouds' own target is incomplete ({}); the game's depth is copied out and back as before", status);
                main.bindWrite(true);
                return false;
            }
            fboColour = colour;
            fboDepth = depth;
            fboStencil = stencil;
        }
        GlStateManager._glBlitFrameBuffer(0, 0, main.width, main.height, 0, 0, main.width, main.height, GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);
        GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, cloudFbo);
        return true;
    }

    private static void draw(int depthTexture, Matrix4f cloudProjection, int width, int height) {
        GlStateManager._glUseProgram(program);
        RenderSystem.activeTexture(GL13.GL_TEXTURE0);
        RenderSystem.bindTexture(depthTexture);
        GL20.glUniform1i(uDepth, 0);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            FloatBuffer buffer = stack.mallocFloat(16);
            GL20.glUniformMatrix4fv(uInverse, false, DH_INVERSE_PROJECTION.get(buffer));
            GL20.glUniformMatrix4fv(uProjection, false, cloudProjection.get(buffer));
            FloatBuffer turn = stack.mallocFloat(9);
            GL20.glUniformMatrix3fv(uTurn, false, RenderSystem.getInverseViewRotationMatrix().get(turn));
        }
        GL20.glUniform2f(uScreen, width, height);
        float[] planet = net.camacraft.backportedclouds.PlanetBelow.current();
        GL20.glUniform4f(uPlanet, planet[0], planet[1], planet[2], planet[3]);
        GL20.glUniform1f(uGround, planet[5]);
        refreshDepthConvention();
        String direction = depthDirection;
        String range = depthRange;
        GL20.glUniform1f(uEmpty, "REVERSE_Z".equals(direction) ? 0.0f : 1.0f);
        GL20.glUniform1i(uZeroToOne, "ZERO_TO_POS_ONE".equals(range) ? 1 : 0);

        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LESS);
        RenderSystem.depthMask(true);
        RenderSystem.colorMask(false, false, false, false);
        RenderSystem.disableBlend();
        GlStateManager._glBindVertexArray(vao);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        GlStateManager._glBindVertexArray(0);

        RenderSystem.colorMask(true, true, true, true);
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.bindTexture(0);
        // ShaderInstance remembers the last program it bound: clear that, or the cloud shader would skip its bind
        ShaderInstance any = GameRenderer.getPositionShader();
        if (any != null) any.clear();
        else GlStateManager._glUseProgram(0);
    }

    private static String depthDirection = "", depthRange = "";
    private static long depthConventionRead;
    private static boolean depthConventionKnown;

    /** DH's depth direction and range, read once a second (1.0.10: two reflective lookups every frame before). */
    private static void refreshDepthConvention() {
        long now = System.nanoTime();
        if (depthConventionKnown && now - depthConventionRead < 1_000_000_000L) return;
        depthConventionKnown = true;
        depthConventionRead = now;
        depthDirection = enumName("getDepthDirection");
        depthRange = enumName("getDepthRange");
    }

    /** DH 3.3+'s depth direction or range (absent before: forward Z, -1..1), by name. */
    private static String enumName(String method) {
        try {
            Object value = DhApi.Delayed.renderProxy.getClass().getMethod(method).invoke(DhApi.Delayed.renderProxy);
            return value == null ? "" : value.toString();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return "";
        }
    }

    private static final String VERTEX = """
            #version 150
            // one triangle over the whole screen
            void main() {
                vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
            }
            """;

    private static final String FRAGMENT = """
            #version 150
            uniform sampler2D DhDepth;            // DH's LOD depth, drawn with DH's projection
            uniform mat4 DhInverseProjection;
            uniform mat4 CloudProjection;         // the projection the clouds are drawn with
            uniform vec2 ScreenSize;
            uniform float DhEmptyDepth;           // what DH's depth holds where it drew nothing (1, or 0 with reverse Z)
            uniform int DhZeroToOne;              // DH's depth range is 0..1 rather than -1..1
            uniform mat3 InverseViewTurn;         // view space to the world's axes
            uniform vec4 PlanetBelow;             // VS Genesis' planet drawn as the ground: its centre from the camera, its half width
            uniform float PlanetGround;           // by how much the land past its edge is gone (0 near the ground, 1 high up)
            out vec4 fragColor;
            void main() {
                vec2 uv = gl_FragCoord.xy / ScreenSize;
                float d = texture(DhDepth, uv).r;
                if (d == DhEmptyDepth) discard;
                vec4 view = DhInverseProjection * vec4(uv * 2.0 - 1.0, DhZeroToOne != 0 ? d : d * 2.0 - 1.0, 1.0);
                vec3 at = view.xyz / view.w;
                if (PlanetGround > 0.0) {
                    // the land past the planet's edge fades with the height (Space Events): it hides less and less of the
                    // clouds that bend down round the planet there, as if it lay further and further back
                    vec3 rel = InverseViewTurn * at;
                    float face = PlanetBelow.y + PlanetBelow.w;
                    vec2 hit = rel.y < -0.001 ? rel.xz * (face / rel.y) - PlanetBelow.xz : vec2(1.0e9);
                    if (max(abs(hit.x), abs(hit.y)) > PlanetBelow.w * 0.98) {
                        if (PlanetGround > 0.98) discard;
                        at /= 1.0 - PlanetGround;
                    }
                }
                vec4 clip = CloudProjection * vec4(at, 1.0);
                float depth = clip.z / clip.w * 0.5 + 0.5;
                if (depth <= 0.0) discard;
                // an LOD past the far plane still hides the clouds that are past it
                gl_FragDepth = min(depth, 0.99999994);
                fragColor = vec4(0.0);
            }
            """;

    private static void compile() {
        int vertex = shader(GL20.GL_VERTEX_SHADER, VERTEX);
        int fragment = shader(GL20.GL_FRAGMENT_SHADER, FRAGMENT);
        program = GL20.glCreateProgram();
        GL20.glAttachShader(program, vertex);
        GL20.glAttachShader(program, fragment);
        GL20.glLinkProgram(program);
        GL20.glDeleteShader(vertex);
        GL20.glDeleteShader(fragment);
        if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
            String log = GL20.glGetProgramInfoLog(program);
            GL20.glDeleteProgram(program);
            program = 0;
            throw new IllegalStateException("LOD depth program link failed: " + log);
        }
        uDepth = GL20.glGetUniformLocation(program, "DhDepth");
        uInverse = GL20.glGetUniformLocation(program, "DhInverseProjection");
        uProjection = GL20.glGetUniformLocation(program, "CloudProjection");
        uScreen = GL20.glGetUniformLocation(program, "ScreenSize");
        uEmpty = GL20.glGetUniformLocation(program, "DhEmptyDepth");
        uZeroToOne = GL20.glGetUniformLocation(program, "DhZeroToOne");
        uTurn = GL20.glGetUniformLocation(program, "InverseViewTurn");
        uPlanet = GL20.glGetUniformLocation(program, "PlanetBelow");
        uGround = GL20.glGetUniformLocation(program, "PlanetGround");
        vao = GL30.glGenVertexArrays();
    }

    private static int shader(int type, String source) {
        int shader = GL20.glCreateShader(type);
        GL20.glShaderSource(shader, source);
        GL20.glCompileShader(shader);
        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            String log = GL20.glGetShaderInfoLog(shader);
            GL20.glDeleteShader(shader);
            throw new IllegalStateException("LOD depth shader compile failed: " + log);
        }
        return shader;
    }
}
