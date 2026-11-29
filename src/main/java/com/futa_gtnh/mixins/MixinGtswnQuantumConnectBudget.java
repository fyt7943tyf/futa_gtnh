package com.futa_gtnh.mixins;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

import com.futa_gtnh.Config;

/**
 * 提高 GTSWN 量子节点 {@code hasConnectionBudget()} 的单 tick 全局建连预算上限。
 *
 * <p>
 * GTSWN 原版写死 {@code MAX_CONNECTS_PER_TICK = 2}。当世界中有数百个量子节点时，服务器重启后需要 10 秒以上才能全部重连，
 * 超过 GT 多方块 {@code mStartUpCheck = 100} ticks（5 秒）窗口，导致依赖量子桥供电/供料的存储输入仓/总线集中停机。
 * 此处仅替换 {@code hasConnectionBudget()} 里的常量 {@code 2}，保留 GTSWN 原有的 20 tick 错峰相位逻辑，且 {@code require = 0}
 * 可在未来 GTSWN 移除该硬编码常量时静默退场。
 */
@Pseudo
@Mixin(targets = "com.miaokatze.gtswn.common.tile.TileEntityNetworkQuantumNode", remap = false)
public abstract class MixinGtswnQuantumConnectBudget {

    @ModifyConstant(method = "hasConnectionBudget()Z", constant = @Constant(intValue = 2), require = 0, remap = false)
    private static int futa$raiseConnectBudget(int original) {
        return Math.max(original, Config.gtswnQuantumConnectsPerTick);
    }
}
