package com.futa_gtnh.spacecenter;

import gregtech.GTMod;
import gregtech.api.objects.GTUOFluid;
import gregtech.api.objects.XSTR;
import gregtech.common.UndergroundOil;

/**
 * 虚拟油田：复现 GT 地下流体的上界产量口径，并提供单区块探测给 {@code /futaspacer probe}。
 *
 * <p>
 * 对齐 {@link UndergroundOil#undergroundOil}：
 * <ul>
 * <li>油田配置里 {@code MaxAmount} 代表该油田的最大理论存量（以 {@link #DIVIDER} 5000 为分母，
 * 实际存储量 = {@code MaxAmount × 5000}，参见 {@link GTUOFluid#getRandomAmount}）；</li>
 * <li>默认无超频抽取速度 {@code speed = 0.5F}（参见 {@code MTEOilDrillBase.computeSpeed}）；</li>
 * <li>因此单区块每 8t 周期的理论最大上界产量 = {@code floor(MaxAmount * 0.5)} mB。</li>
 * </ul>
 */
public final class VirtualOilField {

    /** GT 的产量分母（{@link UndergroundOil#DIVIDER}）。 */
    public static final int DIVIDER = 5000;

    /** 默认（无超频）档的抽取速度，见 {@code MTEOilDrillBase.computeSpeed}。 */
    public static final float DEFAULT_SPEED = 0.5F;

    private VirtualOilField() {}

    /**
     * 某颗星球上某油田流体的单区块理论最大上界产量（mB / 8t 周期，不衰减）。
     */
    public static int upperBoundPerChunkPerCycle(GTUOFluid fluid) {
        if (fluid == null || fluid.MaxAmount <= 0) return 0;
        return (int) Math.floor(fluid.MaxAmount * (double) DEFAULT_SPEED);
    }

    /**
     * 计算指定单个区块的原始随机油田数据（供 {@code /futaspacer probe} 与实地对照使用）。
     */
    public static PristineField pristine(int dimId, long worldSeed, int chunkX, int chunkZ) {
        gregtech.api.objects.GTUODimension dimension = GTMod.proxy.mUndergroundOil.GetDimension(dimId);
        if (dimension == null) return null;
        final XSTR rng = new XSTR(worldSeed + dimId * 2L + (chunkX >> 3) + 8267L * (chunkZ >> 3));
        GTUOFluid fluid = dimension.getRandomFluid(rng);
        if (fluid == null || fluid.getFluid() == null) return null;
        int veinAverage = fluid.getRandomAmount(rng);
        for (int i = 0; i < (((chunkX & 0x7) << 3) | chunkZ & 0x7); i++) {
            rng.next(24);
        }
        int amount = (int) ((float) veinAverage * (0.75f + rng.nextFloat() / 2f));
        return new PristineField(fluid, amount);
    }

    /** 一个区块的原始（未开采）油田（probe 调试用）。 */
    public static final class PristineField {

        public final GTUOFluid fluid;
        public final int amount;

        PristineField(GTUOFluid fluid, int amount) {
            this.fluid = fluid;
            this.amount = amount;
        }

        public int upperBoundPerCycle() {
            return (int) Math.floor(amount * (double) DEFAULT_SPEED / DIVIDER);
        }
    }
}
