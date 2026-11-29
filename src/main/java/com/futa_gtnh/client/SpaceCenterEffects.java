package com.futa_gtnh.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.util.IIcon;
import net.minecraft.world.World;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.common.util.ForgeDirection;

import org.lwjgl.opengl.GL11;

import com.futa_gtnh.FutaGtnhMod;
import com.futa_gtnh.spacecenter.MTESpaceMiningCenter;
import com.futa_gtnh.spacecenter.SpaceCenterGeometry;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import gregtech.api.GregTechAPI;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gtneioreplugin.plugin.block.ModBlocks;
import gtneioreplugin.util.DimensionHelper;
import tectech.thing.casing.TTCasingsContainer;

/**
 * 深空采矿指挥中心（7×7×8 塔体）的客户端渲染特效（{@code RenderWorldLastEvent}）。
 *
 * <ul>
 * <li><b>待机态</b>：Y+4 超导线圈镂空环内的微弱青色能流环与中心核微光；</li>
 * <li><b>运行态</b>：
 * <ul>
 * <li>4 根角塔天线（Y+7 顶面）向上射出 7 格上行链路光柱与错相脉冲；</li>
 * <li>4 个内圈发射节点（Y+6 顶面）斜向聚束至顶盖上空全息球心；</li>
 * <li>中央垂直等离子导管穿过 Y+4 线圈环直抵全息球；</li>
 * <li>旋转的 3D GT NEI Ore Plugin 星球方块全息投影（23.5° 倾角 + 2 道反向倾斜卫星彗尾环，
 * 不支持的维度回退为线框全息八面体）。</li>
 * </ul>
 * </li>
 * </ul>
 *
 * <p>
 * 性能：每 20 tick 刷新一次可见机械缓存（128 格内算光束、64 格内算全息细节、48 格内极稀疏粒子）；
 * 其余帧仅绘制少量合批四边面，对帧率影响极低。
 */
@SideOnly(Side.CLIENT)
public class SpaceCenterEffects {

    private static final int SCAN_INTERVAL = 20;
    private static final double SCAN_DISTANCE = 128D;
    private static final double DETAIL_DISTANCE = 64D;
    private static final double PARTICLE_DISTANCE = 48D;

    private static final int ORBIT_SEGMENTS = 28;
    private static final double ORBIT_WIDTH = 0.024D;
    private static final double TILT_SIN = Math.sin(Math.toRadians(24D));
    private static final double TILT_COS = Math.cos(Math.toRadians(24D));

    private static final double SPIRE_BEAM_HEIGHT = 7.0D;
    private static final double HOLO_CENTER_OFFSET_Y = 7.75D;
    private static final double HOLO_CUBE_SIZE = 1.25D;

    private static boolean loggedFailure;

    private static final class Rig {

        final SpaceCenterGeometry.Anchors anchors;
        final boolean active;
        final int holoIndex;
        double distanceSq;

        Rig(SpaceCenterGeometry.Anchors anchors, boolean active, int holoIndex) {
            this.anchors = anchors;
            this.active = active;
            this.holoIndex = holoIndex;
        }
    }

    private long lastScanTick = Long.MIN_VALUE;
    private final List<Rig> rigs = new ArrayList<>();

    @SubscribeEvent
    public void onRenderWorldLast(RenderWorldLastEvent event) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer == null || mc.theWorld == null) return;

        long tick = mc.theWorld.getTotalWorldTime();
        if (tick < lastScanTick || tick - lastScanTick >= SCAN_INTERVAL) {
            lastScanTick = tick;
            try {
                scan(mc);
            } catch (Throwable t) {
                logOnce(t);
                return;
            }
        }
        if (rigs.isEmpty()) return;

        try {
            render();
        } catch (Throwable t) {
            logOnce(t);
        }
    }

    private void scan(Minecraft mc) {
        rigs.clear();
        World world = mc.theWorld;
        double px = mc.thePlayer.posX, py = mc.thePlayer.posY, pz = mc.thePlayer.posZ;
        double scanSq = SCAN_DISTANCE * SCAN_DISTANCE;
        SpaceCenterGeometry.BlockPresenceCheck probe = new SpaceCenterGeometry.BlockPresenceCheck() {

            @Override
            public boolean isEmitterAt(int x, int y, int z) {
                return TTCasingsContainer.sBlockCasingsTT != null
                    && world.getBlock(x, y, z) == TTCasingsContainer.sBlockCasingsTT
                    && world.getBlockMetadata(x, y, z) == 3;
            }

            @Override
            public boolean isCoilAt(int x, int y, int z) {
                return GregTechAPI.sBlockCasings1 != null && world.getBlock(x, y, z) == GregTechAPI.sBlockCasings1
                    && world.getBlockMetadata(x, y, z) == 15;
            }
        };

        for (Object o : world.loadedTileEntityList) {
            if (!(o instanceof IGregTechTileEntity gte)) continue;
            if (!(gte.getMetaTileEntity() instanceof MTESpaceMiningCenter center)) continue;
            double dx = gte.getXCoord() + 0.5D - px;
            double dy = gte.getYCoord() + 0.5D - py;
            double dz = gte.getZCoord() + 0.5D - pz;
            double distanceSq = dx * dx + dy * dy + dz * dz;
            if (distanceSq > scanSq) continue;

            ForgeDirection back = gte.getFrontFacing()
                .getOpposite();
            SpaceCenterGeometry.Anchors anchors = SpaceCenterGeometry
                .compute(gte.getXCoord(), gte.getYCoord(), gte.getZCoord(), back.offsetX, back.offsetZ);
            if (!SpaceCenterGeometry.isTowerPresent(anchors, probe)) continue;

            Rig rig = new Rig(anchors, gte.isActive(), center.clientHoloIndex());
            rig.distanceSq = distanceSq;
            rigs.add(rig);

            if (rig.active && distanceSq <= PARTICLE_DISTANCE * PARTICLE_DISTANCE) {
                spawnParticles(world, rig);
            }
        }
    }

    private static void spawnParticles(World world, Rig rig) {
        Random random = world.rand;
        double hx = rig.anchors.centerX + 0.5D;
        double hy = rig.anchors.baseY + HOLO_CENTER_OFFSET_Y;
        double hz = rig.anchors.centerZ + 0.5D;

        if (random.nextInt(2) == 0) {
            double theta = random.nextDouble() * Math.PI * 2.0D;
            double radius = 0.7D + random.nextDouble() * 0.25D;
            world.spawnParticle(
                "magicCrit",
                hx + Math.cos(theta) * radius,
                hy + (random.nextDouble() - 0.5D) * 0.8D,
                hz + Math.sin(theta) * radius,
                0.0D,
                0.025D + random.nextDouble() * 0.025D,
                0.0D);
        }
        if (!rig.anchors.cornerAntennas.isEmpty()) {
            int[] spire = rig.anchors.cornerAntennas.get(random.nextInt(rig.anchors.cornerAntennas.size()));
            world.spawnParticle(
                "portal",
                spire[0] + 0.5D,
                spire[1] + 1.05D,
                spire[2] + 0.5D,
                0.0D,
                0.06D + random.nextDouble() * 0.06D,
                0.0D);
        }
    }

    private void render() {
        double time = System.currentTimeMillis() / 1000.0D;
        Tessellator tessellator = Tessellator.instance;

        GL11.glPushMatrix();
        GL11.glTranslated(-RenderManager.renderPosX, -RenderManager.renderPosY, -RenderManager.renderPosZ);
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);

        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glDisable(GL11.GL_LIGHTING);
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE);
        GL11.glDepthMask(false);

        double camX = RenderManager.renderPosX, camY = RenderManager.renderPosY, camZ = RenderManager.renderPosZ;
        double detailSq = DETAIL_DISTANCE * DETAIL_DISTANCE;

        for (Rig rig : rigs) {
            boolean near = rig.distanceSq <= detailSq;
            if (near) drawCoilStandbyRing(tessellator, rig, time, camX, camY, camZ);
            if (rig.active) {
                drawActiveBeams(tessellator, rig, time);
                if (near && rig.holoIndex >= 0) {
                    drawHologramPlanet(tessellator, rig, time, camX, camY, camZ);
                }
            }
        }

        GL11.glPopAttrib();
        GL11.glPopMatrix();
    }

    /** Y+4 超导线圈孔洞内的待机/运行旋转光环。 */
    private static void drawCoilStandbyRing(Tessellator t, Rig rig, double time, double camX, double camY,
        double camZ) {
        double cx = rig.anchors.centerX + 0.5D;
        double cy = rig.anchors.baseY + 4.5D;
        double cz = rig.anchors.centerZ + 0.5D;
        float base = rig.active ? 0.16F : 0.05F;
        float comet = rig.active ? 0.85F : 0.25F;
        double phase = frac(time * 0.45D);

        t.startDrawingQuads();
        orbit(t, cx, cy, cz, camX, camY, camZ, 0.72D, 1D, 0D, 0D, 0D, 0D, 1D, phase, base, comet, 0.25F, 0.90F, 1.00F);
        t.draw();
    }

    /** 4 根角塔上行光柱 + 4 道内圈发射器聚束 + 中央垂直导管。 */
    private static void drawActiveBeams(Tessellator t, Rig rig, double time) {
        double hx = rig.anchors.centerX + 0.5D;
        double hy = rig.anchors.baseY + HOLO_CENTER_OFFSET_Y + Math.sin(time * 1.4D) * 0.08D;
        double hz = rig.anchors.centerZ + 0.5D;
        float breathe = 0.75F + 0.25F * (float) Math.sin(time * 2.4D);

        t.startDrawingQuads();

        // 1) 4 根角部信号塔顶端向上射出细光柱 + 错相上行脉冲
        int idx = 0;
        for (int[] spire : rig.anchors.cornerAntennas) {
            double ax = spire[0] + 0.5D, top = spire[1] + 1.0D, az = spire[2] + 0.5D;
            beam(
                t,
                ax,
                top,
                az,
                ax,
                top + SPIRE_BEAM_HEIGHT,
                az,
                0.045D,
                0.015D,
                0.50F * breathe,
                0F,
                0.35F,
                0.85F,
                1.00F);
            double phase = frac(time * 0.65D + idx * 0.25D);
            double head = phase * SPIRE_BEAM_HEIGHT;
            double tail = Math.max(0D, head - 1.6D);
            if (head > 0.05D) {
                beam(
                    t,
                    ax,
                    top + tail,
                    az,
                    ax,
                    top + head,
                    az,
                    0.09D,
                    0.035D,
                    0.95F * (float) Math.sin(phase * Math.PI),
                    0F,
                    0.70F,
                    0.95F,
                    1.00F);
            }
            idx++;
        }

        // 2) 4 个内圈高级计算机发射节点聚束至中心全息星球
        for (int[] emitter : rig.anchors.emitters) {
            double ex = emitter[0] + 0.5D, ey = emitter[1] + 1.0D, ez = emitter[2] + 0.5D;
            beam(t, ex, ey, ez, hx, hy, hz, 0.038D, 0.018D, 0.55F * breathe, 0.25F, 0.30F, 0.90F, 1.00F);
        }

        // 3) 中央等离子导束（Y+4.2 → 全息球心）
        beam(
            t,
            hx,
            rig.anchors.baseY + 4.2D,
            hz,
            hx,
            hy,
            hz,
            0.09D,
            0.03D,
            0.42F * breathe,
            0.12F,
            0.20F,
            0.80F,
            1.00F);
        annulus(t, hx, rig.anchors.baseY + 4.98D, hz, 0.20D, 0.52D, 0.22F + 0.12F * breathe, 0.35F, 0.92F, 1.00F);

        t.draw();
    }

    /** 旋转的 3D GT NEI Ore Plugin 星球方块全息投影 + 双反向轨道环。 */
    private static void drawHologramPlanet(Tessellator t, Rig rig, double time, double camX, double camY, double camZ) {
        double bob = Math.sin(time * 1.4D) * 0.08D;
        double cx = rig.anchors.centerX + 0.5D;
        double cy = rig.anchors.baseY + HOLO_CENTER_OFFSET_Y + bob;
        double cz = rig.anchors.centerZ + 0.5D;

        // 1) 两条反向倾斜卫星轨道环（青/品红彗尾）
        float base = 0.14F;
        float comet = 0.85F;
        double phaseA = frac(time * 0.45D);
        double phaseB = frac(-time * 0.36D);
        t.startDrawingQuads();
        orbit(
            t,
            cx,
            cy,
            cz,
            camX,
            camY,
            camZ,
            1.15D,
            1D,
            0D,
            0D,
            0D,
            TILT_SIN,
            TILT_COS,
            phaseA,
            base,
            comet,
            0.35F,
            0.92F,
            1.00F);
        orbit(
            t,
            cx,
            cy,
            cz,
            camX,
            camY,
            camZ,
            1.02D,
            0D,
            0D,
            1D,
            -TILT_SIN,
            TILT_COS,
            0D,
            phaseB,
            base,
            comet,
            0.75F,
            0.45F,
            1.00F);
        t.draw();

        // 2) 3D 星球方块（优先使用 GT NEI Ore Plugin 的 BlockDimensionDisplay 贴图）
        Block planetBlock = resolveDimensionBlock(rig.holoIndex);
        if (planetBlock != null) {
            drawTexturedPlanetCube(t, planetBlock, cx, cy, cz, time);
        } else {
            drawFallbackWireCube(t, cx, cy, cz, time);
        }
    }

    private static Block resolveDimensionBlock(int holoIndex) {
        if (holoIndex < 0 || holoIndex >= MTESpaceMiningCenter.HOLO_FALLBACK_SLOT) return null;
        DimensionHelper.Dimension dim = DimensionHelper.getByIndex(holoIndex);
        if (dim == null || dim.abbr() == null) return null;
        return ModBlocks.getBlock(dim.abbr());
    }

    private static void drawTexturedPlanetCube(Tessellator t, Block block, double cx, double cy, double cz,
        double time) {
        Minecraft.getMinecraft()
            .getTextureManager()
            .bindTexture(TextureMap.locationBlocksTexture);

        GL11.glPushMatrix();
        GL11.glTranslated(cx, cy, cz);
        GL11.glRotated(time * 32.0D, 0D, 1D, 0D);
        GL11.glRotated(23.5D, 1D, 0D, 0D);

        // 保留星球表面质感同时带轻微全息半透明与脉冲微光
        float flicker = 0.80F + 0.08F * (float) Math.sin(time * 6.2D);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL11.glEnable(GL11.GL_TEXTURE_2D);

        double h = HOLO_CUBE_SIZE * 0.5D;
        t.startDrawingQuads();
        t.setColorRGBA_F(0.85F, 0.96F, 1.00F, flicker);

        // 0=-Y, 1=+Y, 2=-Z, 3=+Z, 4=-X, 5=+X
        addCubeFace(t, block.getIcon(0, 0), -h, -h, -h, h, -h, -h, h, -h, h, -h, -h, h);
        addCubeFace(t, block.getIcon(1, 0), -h, h, h, h, h, h, h, h, -h, -h, h, -h);
        addCubeFace(t, block.getIcon(2, 0), h, -h, -h, -h, -h, -h, -h, h, -h, h, h, -h);
        addCubeFace(t, block.getIcon(3, 0), -h, -h, h, h, -h, h, h, h, h, -h, h, h);
        addCubeFace(t, block.getIcon(4, 0), -h, -h, -h, -h, -h, h, -h, h, h, -h, h, -h);
        addCubeFace(t, block.getIcon(5, 0), h, -h, h, h, -h, -h, h, h, -h, h, h, h);

        t.draw();
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE);
        GL11.glPopMatrix();
    }

    private static void addCubeFace(Tessellator t, IIcon icon, double x0, double y0, double z0, double x1, double y1,
        double z1, double x2, double y2, double z2, double x3, double y3, double z3) {
        if (icon == null) return;
        float u0 = icon.getMinU(), v0 = icon.getMinV();
        float u1 = icon.getMaxU(), v1 = icon.getMaxV();
        t.setTextureUV(u0, v1);
        t.addVertex(x0, y0, z0);
        t.setTextureUV(u1, v1);
        t.addVertex(x1, y1, z1);
        t.setTextureUV(u1, v0);
        t.addVertex(x2, y2, z2);
        t.setTextureUV(u0, v0);
        t.addVertex(x3, y3, z3);
    }

    private static void drawFallbackWireCube(Tessellator t, double cx, double cy, double cz, double time) {
        GL11.glPushMatrix();
        GL11.glTranslated(cx, cy, cz);
        GL11.glRotated(time * 36.0D, 0D, 1D, 0D);
        GL11.glRotated(23.5D, 1D, 0D, 0D);

        double h = HOLO_CUBE_SIZE * 0.45D;
        t.startDrawingQuads();
        t.setColorRGBA_F(0.35F, 0.90F, 1.00F, 0.45F);
        // 6 translucent holo faces
        t.addVertex(-h, -h, h);
        t.addVertex(h, -h, h);
        t.addVertex(h, h, h);
        t.addVertex(-h, h, h);

        t.addVertex(h, -h, -h);
        t.addVertex(-h, -h, -h);
        t.addVertex(-h, h, -h);
        t.addVertex(h, h, -h);

        t.addVertex(-h, -h, -h);
        t.addVertex(-h, -h, h);
        t.addVertex(-h, h, h);
        t.addVertex(-h, h, -h);

        t.addVertex(h, -h, h);
        t.addVertex(h, -h, -h);
        t.addVertex(h, h, -h);
        t.addVertex(h, h, h);

        t.addVertex(-h, h, h);
        t.addVertex(h, h, h);
        t.addVertex(h, h, -h);
        t.addVertex(-h, h, -h);

        t.addVertex(-h, -h, -h);
        t.addVertex(h, -h, -h);
        t.addVertex(h, -h, h);
        t.addVertex(-h, -h, h);
        t.draw();
        GL11.glPopMatrix();
    }

    // ------------------------------------------------------------------
    // 图元
    // ------------------------------------------------------------------

    private static void orbit(Tessellator t, double cx, double cy, double cz, double camX, double camY, double camZ,
        double radius, double e1x, double e1y, double e1z, double e2x, double e2y, double e2z, double phase, float base,
        float comet, float r, float g, float b) {
        double px = 0D, py = 0D, pz = 0D;
        float previousAlpha = 0F;
        for (int i = 0; i <= ORBIT_SEGMENTS; i++) {
            double angle = (double) i / ORBIT_SEGMENTS * Math.PI * 2.0D;
            double cos = Math.cos(angle), sin = Math.sin(angle);
            double x = cx + radius * (cos * e1x + sin * e2x);
            double y = cy + radius * (cos * e1y + sin * e2y);
            double z = cz + radius * (cos * e1z + sin * e2z);
            float alpha = base + comet * (float) Math.pow(frac(phase - (double) i / ORBIT_SEGMENTS), 3.0D);
            if (i > 0) {
                segment(t, px, py, pz, x, y, z, previousAlpha, alpha, camX, camY, camZ, r, g, b);
            }
            px = x;
            py = y;
            pz = z;
            previousAlpha = alpha;
        }
    }

    private static void segment(Tessellator t, double x0, double y0, double z0, double x1, double y1, double z1,
        float a0, float a1, double camX, double camY, double camZ, float r, float g, float b) {
        double dx = x1 - x0, dy = y1 - y0, dz = z1 - z0;
        double vx = camX - (x0 + x1) * 0.5D, vy = camY - (y0 + y1) * 0.5D, vz = camZ - (z0 + z1) * 0.5D;
        double wx = dy * vz - dz * vy, wy = dz * vx - dx * vz, wz = dx * vy - dy * vx;
        double length = Math.sqrt(wx * wx + wy * wy + wz * wz);
        if (length < 1.0E-6D) return;
        double k = ORBIT_WIDTH / length;
        wx *= k;
        wy *= k;
        wz *= k;

        t.setColorRGBA_F(r, g, b, a0);
        t.addVertex(x0 - wx, y0 - wy, z0 - wz);
        t.addVertex(x0 + wx, y0 + wy, z0 + wz);
        t.setColorRGBA_F(r, g, b, a1);
        t.addVertex(x1 + wx, y1 + wy, z1 + wz);
        t.addVertex(x1 - wx, y1 - wy, z1 - wz);
    }

    private static void beam(Tessellator t, double x0, double y0, double z0, double x1, double y1, double z1, double w0,
        double w1, float a0, float a1, float r, float g, float b) {
        ribbon(t, x0, y0, z0, x1, y1, z1, w0, w1, true, a0, a1, r, g, b);
        ribbon(t, x0, y0, z0, x1, y1, z1, w0, w1, false, a0, a1, r, g, b);
    }

    private static void ribbon(Tessellator t, double x0, double y0, double z0, double x1, double y1, double z1,
        double w0, double w1, boolean alongX, float a0, float a1, float r, float g, float b) {
        double ax = alongX ? w0 : 0D, az = alongX ? 0D : w0;
        double bx = alongX ? w1 : 0D, bz = alongX ? 0D : w1;
        t.setColorRGBA_F(r, g, b, a0);
        t.addVertex(x0 - ax, y0, z0 - az);
        t.addVertex(x0 + ax, y0, z0 + az);
        t.setColorRGBA_F(r, g, b, a1);
        t.addVertex(x1 + bx, y1, z1 + bz);
        t.addVertex(x1 - bx, y1, z1 - bz);
    }

    private static void annulus(Tessellator t, double cx, double y, double cz, double inner, double outer, double alpha,
        float r, float g, float b) {
        for (int i = 0; i < ORBIT_SEGMENTS; i++) {
            double a0 = (double) i / ORBIT_SEGMENTS * Math.PI * 2.0D;
            double a1 = (double) (i + 1) / ORBIT_SEGMENTS * Math.PI * 2.0D;
            t.setColorRGBA_F(r, g, b, (float) (alpha * 0.35D));
            t.addVertex(cx + Math.cos(a0) * inner, y, cz + Math.sin(a0) * inner);
            t.addVertex(cx + Math.cos(a1) * inner, y, cz + Math.sin(a1) * inner);
            t.setColorRGBA_F(r, g, b, (float) alpha);
            t.addVertex(cx + Math.cos(a1) * outer, y, cz + Math.sin(a1) * outer);
            t.addVertex(cx + Math.cos(a0) * outer, y, cz + Math.sin(a0) * outer);
        }
    }

    private static double frac(double value) {
        return value - Math.floor(value);
    }

    private static void logOnce(Throwable t) {
        if (!loggedFailure) {
            loggedFailure = true;
            FutaGtnhMod.LOG.warn("深空采矿指挥中心：绘制特效失败（后续不再重复报告）", t);
        }
    }
}
