package net.camacraft.backportedclouds;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * The clouds on a VS Genesis planet seen from afar, for {@link PlanetCloudShell} to lay on it (1.0.8; as the world's own
 * clouds since 1.0.11).
 *
 * <p>Where Space Events draws the planet below as the ground, a face of the planet is about 2,800 blocks of world from edge
 * to edge: 233 of the world's 12-block cloud cells. So each face gets {@link #CELLS} square cells (256: one for each texel
 * of the cloud texture, the whole tile once across a face), laid flat on the face as the world's clouds lie flat over the
 * ground. Leaving a world, the clouds on the planet behind are the size of the clouds that were under the ship, and on the
 * face the ship left ({@link #GROUND_FACE}) they are those clouds: the texture is lined up with the world's cloud cell under
 * the camera when the world was last seen from high up ({@link #anchor}) and drifts on as the world's clouds do. From
 * afar the cells are too fine to tell apart and read as a haze (the texture has mipmaps). Until 1.0.11 the texture went
 * once round the whole planet by Mercator's projection, 64 cells a face: clouds four times the size of the world's.
 *
 * <p>The faces meet at the cube's edges with different parts of the tile; the pattern is cut there, where the planet's own
 * picture is too. Baked on the render thread, a table read per cell, when the drift has moved on by a quarter of a cell
 * ({@link #BAKE_TICKS}) or the storms changed; only for bodies being drawn.
 *
 * <p>Storms ({@link #storms}, sent by Space Events, Camafy's weather cells on the overworld's face) are baked into the same
 * cells: inside a storm the texture's clouds thicken towards its middle and wind into it in arms, in three steps of
 * thickness from a plain cloud at its rim to a solid heart. The cells are white; their alpha is the thickness.
 */
public final class PlanetCloudWrap {
    private static final Logger LOGGER = LogUtils.getLogger();
    /** Cells along a side of a face. */
    public static final int CELLS = 256;
    private static final int WIDTH = CELLS * 3, HEIGHT = CELLS * 2;
    /** A quarter of a texel of drift: the world's clouds drift 0.03 blocks a tick, a texel being 12 blocks. */
    private static final int BAKE_TICKS = 100;
    /** {@code PlanetCloudShell.FACES}' -Z face, where Genesis lays out a world's ground. */
    private static final int GROUND_FACE = 5;
    /** How many values describe a storm in {@link #storms}. */
    public static final int STORM_STRIDE = 5;
    /** How strongly a storm's middle thickens the clouds: the soft texture's threshold at full strength, against 0.5 outside. */
    private static final float STORM_THRESHOLD = 0.06F;
    /**
     * How much of what lies under it a cloud hides, in the cells' alpha. From above a cloud's brightness is its thickness: a
     * thin one lets the planet show through and a storm's heart is the whitest thing on the planet. A storm is never grey
     * here, that is its shaded base seen from under it. The shell's shadows take the alpha too, so thick cloud throws the
     * darker shadow.
     */
    private static final float PLAIN_THICKNESS = 0.8F, THUNDER_HEART = 1F, RAIN_HEART = 0.92F;
    /** Texture texels to a half size of a face, inside a storm. */
    private static final float STORM_TEXELS = 136F;
    /** Each face's part of the tile, in texels across and down, so the faces don't show the same clouds. */
    private static final int[][] WINDOWS = {{0, 0}, {64, 128}, {128, 64}, {192, 192}, {96, 32}, {0, 0}};
    /** How many arms wind into a storm, and how much they add to the clouds' thickness. */
    private static final int STORM_ARMS = 3;
    private static final float ARM_WEIGHT = 0.24F;
    /** A storm's thickness comes in steps, as a picture of this size would have it: its rim a plain cloud, then half way, its heart thickest. */
    private static final float MIDDLE_FROM = 0.3F, HEART_FROM = 0.6F;

    private static boolean[] mask;
    private static float[] soft;
    private static int maskWidth, maskHeight;
    /** Per body: the world's place under the camera when its world was last seen from high up (x, z), and how far the world's clouds had drifted beyond the game time's share, in blocks. */
    private static final Map<ResourceLocation, double[]> ANCHORS = new HashMap<>();
    private static int generation;
    private static boolean failed;
    private static final Map<ResourceLocation, Layer> LAYERS = new HashMap<>();
    private static final Map<ResourceLocation, float[]> STORMS = new HashMap<>();
    private static int stormVersion;
    private static long lastBakeNanos, bakes;

    private static final class Layer {
        final DynamicTexture texture = new DynamicTexture(WIDTH, HEIGHT, false);
        final ResourceLocation location;
        final ResourceLocation body;
        final float seedU, seedV;
        long bakedStep = Long.MIN_VALUE;
        double[] bakedAnchor;
        int bakedGeneration = -1, bakedStorms = -1;

        Layer(ResourceLocation body) {
            this.body = body;
            this.location = new ResourceLocation(BackportedClouds.MODID, "planet_clouds/" + body.getNamespace() + "/" + body.getPath());
            // Earth keeps the texture as it is; every other world its own part of it
            boolean earth = "minecraft".equals(body.getNamespace()) && "overworld".equals(body.getPath());
            int hash = body.hashCode();
            this.seedU = earth ? 0F : (hash & 0xFFFF) / 65536F;
            this.seedV = earth ? 0F : ((hash >>> 16) & 0xFFFF) / 65536F;
        }
    }

    private PlanetCloudWrap() {}

    /** After a resource reload: the texture is read again and every layer baked again. */
    public static void invalidate() {
        mask = null;
        soft = null;
        failed = false;
    }

    /** {@code body}'s wrap baked for this moment, as a texture of six faces, three across and two down; null if the cloud texture can't be read. */
    static ResourceLocation texture(Minecraft mc, ResourceLocation body, double ticks) {
        if (mask == null && !read(mc)) return null;
        Layer layer = LAYERS.get(body);
        if (layer == null) {
            layer = new Layer(body);
            mc.getTextureManager().register(layer.location, layer.texture);
            LAYERS.put(body, layer);
        }
        long step = (long) Math.floor(ticks / BAKE_TICKS);
        double[] anchor = ANCHORS.get(body);
        if (layer.bakedStep != step || layer.bakedGeneration != generation || layer.bakedStorms != stormVersion || layer.bakedAnchor != anchor) {
            layer.bakedAnchor = anchor;
            bake(layer, step * BAKE_TICKS);
            layer.texture.upload();
            // far off a cell is smaller than a pixel: averaged there (a haze of cloud), square cells up close
            layer.texture.bind();
            org.lwjgl.opengl.GL11.glTexParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, org.lwjgl.opengl.GL12.GL_TEXTURE_MAX_LEVEL, 5);
            org.lwjgl.opengl.GL11.glTexParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, org.lwjgl.opengl.GL11.GL_TEXTURE_MIN_FILTER, org.lwjgl.opengl.GL11.GL_LINEAR_MIPMAP_LINEAR);
            org.lwjgl.opengl.GL11.glTexParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, org.lwjgl.opengl.GL11.GL_TEXTURE_MAG_FILTER, org.lwjgl.opengl.GL11.GL_NEAREST);
            org.lwjgl.opengl.GL30.glGenerateMipmap(org.lwjgl.opengl.GL11.GL_TEXTURE_2D);
            layer.bakedStep = step;
            layer.bakedGeneration = generation;
            layer.bakedStorms = stormVersion;
        }
        return layer.location;
    }

    /** Which face of the shell's atlas {@code face} is, across and down. */
    static float atlasU(int face, float s) {
        return (face % 3 + (s + 1F) * 0.5F) / 3F;
    }

    static float atlasV(int face, float t) {
        return (face / 3 + (t + 1F) * 0.5F) / 2F;
    }

    /**
     * The storms on a body's ground now, replacing what was there: for each {@link #STORM_STRIDE} values, its middle
     * along the -Z face's X and Y in half sizes of the face, its radius likewise, its strength from 0 to 1, and 1 for a
     * thunderstorm or 0. Space Events calls this by reflection.
     */
    public static void storms(ResourceLocation body, float[] storms) {
        float[] old = STORMS.get(body);
        if (old == null && (storms == null || storms.length == 0)) return;
        if (old != null && Arrays.equals(old, storms)) return;
        if (storms == null || storms.length == 0) STORMS.remove(body);
        else STORMS.put(body, storms.clone());
        stormVersion++;
    }

    /** No storms anywhere (Space Events, leaving space). */
    public static void clearStorms() {
        if (STORMS.isEmpty()) return;
        STORMS.clear();
        stormVersion++;
    }

    private static boolean read(Minecraft mc) {
        if (failed) return false;
        try (InputStream in = mc.getResourceManager().getResourceOrThrow(CloudTexture.location()).open(); NativeImage image = NativeImage.read(in)) {
            int w = image.getWidth(), h = image.getHeight();
            boolean[] m = new boolean[w * h];
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) m[y * w + x] = (image.getPixelRGBA(x, y) >>> 24) > 127;
            }
            mask = m;
            maskWidth = w;
            maskHeight = h;
            soft = blurred(m, w, h);
            generation++;
            return true;
        } catch (IOException | RuntimeException e) {
            failed = true;
            LOGGER.warn("Backported Clouds: the cloud texture couldn't be read for the planets ({})", e.toString());
            return false;
        }
    }

    /** The mask with its edges spread out, tiling: what a storm thresholds to thicken the clouds. */
    private static float[] blurred(boolean[] m, int w, int h) {
        float[] a = new float[w * h], b = new float[w * h];
        for (int i = 0; i < a.length; i++) a[i] = m[i] ? 1F : 0F;
        for (int pass = 0; pass < 4; pass++) {
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    b[y * w + x] = (a[y * w + x] + a[y * w + Math.floorMod(x - 1, w)] + a[y * w + Math.floorMod(x + 1, w)]
                            + a[Math.floorMod(y - 1, h) * w + x] + a[Math.floorMod(y + 1, h) * w + x]) / 5F;
                }
            }
            float[] t = a;
            a = b;
            b = t;
        }
        return a;
    }

    /**
     * The world of {@code body} is seen from high up, the camera at {@code x, z}: its clouds on the planet are lined up
     * with the world's from here on. {@code driftBlocks} is how far the world's clouds have drifted (Embeddium counts its
     * own ticks), {@code gameTicks} the game time of the same moment.
     */
    public static void anchor(ResourceLocation body, double x, double z, double driftBlocks, double gameTicks) {
        double[] a = ANCHORS.get(body);
        double offset = driftBlocks - gameTicks * 0.03;
        if (a != null && Math.abs(a[0] - x) < 6.0 && Math.abs(a[1] - z) < 6.0 && Math.abs(a[2] - offset) < 6.0) return;
        ANCHORS.put(body, new double[]{x, z, offset});
    }

    private static void bake(Layer layer, double ticks) {
        long start = System.nanoTime();
        NativeImage image = layer.texture.getPixels();
        if (image == null) return;
        // the world's cloud cell under the anchor now: x drifts 0.03 blocks a tick, z sits a third of a cell on
        double[] anchor = layer.bakedAnchor;
        double ax = anchor == null ? 0.0 : anchor[0], az = anchor == null ? 0.0 : anchor[1], offset = anchor == null ? 0.0 : anchor[2];
        long cellX = (long) Math.floor((ax + ticks * 0.03 + offset) / 12.0) + (long) (layer.seedU * maskWidth);
        long cellZ = (long) Math.floor(az / 12.0 + 0.33) + (long) (layer.seedV * maskHeight);
        float[] storms = STORMS.get(layer.body);
        int half = CELLS / 2;
        for (int f = 0; f < 6; f++) {
            int x0 = f % 3 * CELLS, y0 = f / 3 * CELLS;
            boolean groundFace = f == GROUND_FACE;
            boolean stormy = groundFace && storms != null;
            long u0 = cellX + WINDOWS[f][0], v0 = cellZ + WINDOWS[f][1];
            for (int j = 0; j < CELLS; j++) {
                // the -Z face: the world's x along its b axis (j), the world's z against its a axis (i)
                int row = groundFace ? 0 : Math.floorMod(v0 + j, maskHeight) * maskWidth;
                int column = groundFace ? Math.floorMod(u0 + j - half, maskWidth) : 0;
                for (int i = 0; i < CELLS; i++) {
                    boolean cloud = groundFace ? mask[Math.floorMod(v0 + half - 1 - i, maskHeight) * maskWidth + column]
                            : mask[row + Math.floorMod(u0 + i, maskWidth)];
                    float thickness = PLAIN_THICKNESS;
                    if (stormy) {
                        float s = -1F + 2F * (i + 0.5F) / CELLS, t = -1F + 2F * (j + 0.5F) / CELLS;
                        float over = stormOver(storms, t, -s, ticks);
                        if (over >= 0F) {
                            cloud = true;
                            thickness = over;
                        } else if (over < -1.5F) {
                            cloud = false;
                        }
                    }
                    image.setPixelRGBA(x0 + i, y0 + j, (cloud ? (int) (thickness * 255F) << 24 : 0) | 0xFFFFFF);
                }
            }
        }
        lastBakeNanos = System.nanoTime() - start;
        bakes++;
    }

    /** At the -Z face's point {@code x, y}: the thickness of a storm's cloud there, or -1 for no storm there, or -2 for a clear gap inside one. */
    private static float stormOver(float[] storms, float x, float y, double ticks) {
        float result = -1F;
        for (int i = 0; i + STORM_STRIDE <= storms.length; i += STORM_STRIDE) {
            float dx = x - storms[i], dy = y - storms[i + 1], r = storms[i + 2];
            if (r <= 0F) continue;
            float d = Mth.sqrt(dx * dx + dy * dy) / r;
            if (d >= 1F) continue;
            float strength = storms[i + 3] * (1F - d * d);
            // wound in towards the middle, and turning slowly
            float turn = 2.6F * (1F - d) + (float) (ticks * 0.0006 % (2.0 * Math.PI));
            float c = Mth.cos(turn), n = Mth.sin(turn);
            float sx = (dx * c - dy * n) * STORM_TEXELS + storms[i] * 37F, sy = (dx * n + dy * c) * STORM_TEXELS + storms[i + 1] * 37F;
            float arm = Mth.sin(STORM_ARMS * (float) Mth.atan2(dy, dx) + 7F * d + (float) (ticks * 0.0006 % (2.0 * Math.PI)));
            boolean thick = softAt(sx, sy) + ARM_WEIGHT * arm > Mth.lerp(strength, 0.5F, STORM_THRESHOLD);
            if (thick) {
                float heart = storms[i + 4] > 0.5F ? THUNDER_HEART : RAIN_HEART;
                float thickness = strength >= HEART_FROM ? heart : strength >= MIDDLE_FROM ? (PLAIN_THICKNESS + heart) * 0.5F : PLAIN_THICKNESS;
                result = Math.max(result, thickness);
            } else if (result < 0F) {
                result = -2F;
            }
        }
        return result;
    }

    private static float softAt(float x, float y) {
        return soft[Math.floorMod((int) y, maskHeight) * maskWidth + Math.floorMod((int) x, maskWidth)];
    }

    /** What has been baked (the harness reads it). */
    public static String describe() {
        return String.format(Locale.ROOT, "%d bakes, last %.2f ms, %d bodies, %d with storms", bakes, lastBakeNanos / 1.0e6, LAYERS.size(), STORMS.size());
    }
}
