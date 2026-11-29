package com.futa_gtnh.spacecenter;

import net.minecraft.nbt.NBTTagCompound;

/**
 * 虚拟流体钻机：模拟一台对应等级的 GT 油气钻机（Oil Drilling Plant）在目标星球抽油。
 *
 * <p>
 * 行为（对齐 {@code MTEOilDrillBase}）：
 * <ol>
 * <li>首次部署下潜：每周期（{@code 120>>(t+1)} tick）消耗 1 根采矿管道，共
 * {@link #DRILLER_DESCEND_DEPTH} 根（真实机器下到基岩）；</li>
 * <li>到底后周期恒为 8t，每周期产出
 * {@code floor(单区块上界产量 × R² × oilYieldFactor)}（默认 ×0.8，固定产量、不衰减）；</li>
 * <li>支持该星球配置表里的<b>每一种</b>地下流体，切换目标流体后重算固定产量；不消耗钻井液。</li>
 * </ol>
 */
public class SpaceCenterDriller extends SpaceCenterMachine {

    /** 剩余下潜方块数。 */
    public int descendRemaining = DRILLER_DESCEND_DEPTH;
    /** 到底后的固定产出（mB/周期，所选流体；-1 = 未计算）。 */
    private int cachedRate = -1;

    public SpaceCenterDriller(int tier, String planet) {
        super(tier, planet);
    }

    @Override
    public Type type() {
        return Type.DRILLER;
    }

    @Override
    public long euPerTick() {
        return drillerEu(tier);
    }

    @Override
    public int cycleTicks() {
        return descendRemaining > 0 ? Math.max(1, 120 >> voltageTier()) : 8;
    }

    @Override
    public void advance(int ticks, MachineHost host) {
        for (int i = 0; i < ticks; i++) {
            if (pauseReason != null) return;
            progress++;
            if (progress < cycleTicks()) continue;
            progress = 0;
            doCycle(host);
        }
    }

    private void doCycle(MachineHost host) {
        if (descendRemaining > 0) {
            if (!host.consumeMiningPipe()) {
                pauseReason = PAUSE_NO_MINING_PIPE;
                return;
            }
            descendRemaining--;
            return;
        }
        if (cachedRate < 0) cachedRate = computeRate(host);
        if (cachedRate < 0) {
            pauseReason = PAUSE_UNKNOWN_PLANET;
        } else if (cachedRate == 0) {
            pauseReason = PAUSE_NO_OIL_FIELD;
        } else {
            host.emitOil(planet, cachedRate);
        }
    }

    /**
     * 固定上界产量：所选流体单区块上界 × 工作区区块数 {@code R²} × 配置系数（默认 0.8）。
     *
     * @return mB/周期（至少 1）；星球未知返回 -1，无油田或系数≤0返回 0
     */
    private int computeRate(MachineHost host) {
        String fluid = host.drillingFluid(planet);
        if (fluid == null) return 0;
        int perChunk = host.oilFluidUpperBound(planet, fluid);
        if (perChunk <= 0) return perChunk;
        double factor = host.oilYieldFactor();
        if (factor <= 0D) return 0;
        int range = DRILLER_RANGE_CHUNKS[tier - 1];
        return Math.max(1, (int) Math.floor(perChunk * (double) range * range * factor));
    }

    public boolean atBottom() {
        return descendRemaining <= 0;
    }

    /** 换油田 / 换星球后重算固定产量（GUI 回调用）。 */
    public void resetRate() {
        cachedRate = -1;
    }

    @Override
    public void save(NBTTagCompound nbt) {
        nbt.setInteger("descend", descendRemaining);
        nbt.setInteger("rate", cachedRate);
    }

    @Override
    public void load(NBTTagCompound nbt) {
        descendRemaining = Math.max(0, nbt.getInteger("descend"));
        cachedRate = -1;
    }
}
