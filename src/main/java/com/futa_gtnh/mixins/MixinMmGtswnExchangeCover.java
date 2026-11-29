package com.futa_gtnh.mixins;

import net.minecraftforge.common.util.ForgeDirection;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.futa_gtnh.me.GtswnMmExchangeCompat;
import com.llamalad7.mixinextras.sugar.Local;

import gregtech.api.interfaces.tileentity.IGregTechTileEntity;

/**
 * Matter Manipulator 替换模式（Exchange）下重新校准 GTSWN 无线能源/发电机覆盖板。
 *
 * <p>
 * MM 在替换模式下会调用 {@code GTAnalysisResult.migrate()}，并在安装覆盖板时用旧能源仓序列化出来的 {@code coverData}
 * 覆盖写回新覆盖板，导致新仓被锁死在旧电压/安培上。本 Mixin 只在 {@code migrate()} 路径触发重校准，
 * 不影响普通复制粘贴对原有覆盖板配置的保留。
 */
@Pseudo
@Mixin(targets = "com.recursive_pineapple.matter_manipulator.common.building.GTAnalysisResult", remap = false)
public abstract class MixinMmGtswnExchangeCover implements GtswnMmExchangeCompat.MigratedMarker {

    @Unique
    private transient boolean futa$migrated;

    @Override
    public boolean futa$isMigrated() {
        return futa$migrated;
    }

    @Override
    public void futa$setMigrated(boolean migrated) {
        this.futa$migrated = migrated;
    }

    @Inject(method = "migrate()V", at = @At("TAIL"), require = 0, remap = false)
    private void futa$markMigrated(CallbackInfo ci) {
        this.futa$migrated = true;
    }

    @Inject(
        method = "clone()Lcom/recursive_pineapple/matter_manipulator/common/building/GTAnalysisResult;",
        at = @At("RETURN"),
        require = 0,
        remap = false)
    private void futa$copyMigratedFlag(CallbackInfoReturnable<Object> cir) {
        if (!this.futa$migrated) return;
        Object cloned = cir.getReturnValue();
        if (cloned instanceof GtswnMmExchangeCompat.MigratedMarker) {
            ((GtswnMmExchangeCompat.MigratedMarker) cloned).futa$setMigrated(true);
        }
    }

    @Inject(
        method = {
            "installCover(Lcom/recursive_pineapple/matter_manipulator/common/building/BlockAnalyzer$IBlockApplyContext;Lgregtech/api/interfaces/tileentity/IGregTechTileEntity;Lnet/minecraftforge/common/util/ForgeDirection;Lcom/recursive_pineapple/matter_manipulator/common/building/CoverData;)V",
            "updateCover(Lcom/recursive_pineapple/matter_manipulator/common/building/BlockAnalyzer$IBlockApplyContext;Lgregtech/api/interfaces/tileentity/IGregTechTileEntity;Lnet/minecraftforge/common/util/ForgeDirection;Lcom/recursive_pineapple/matter_manipulator/common/building/CoverData;)V" },
        at = @At("TAIL"),
        require = 0,
        remap = false)
    private void futa$recalibrateWirelessCoverAfterMigrate(CallbackInfo ci,
        @Local(argsOnly = true) IGregTechTileEntity tileEntity, @Local(argsOnly = true) ForgeDirection side) {
        if (!this.futa$migrated) return;
        GtswnMmExchangeCompat.recalibrateIfWirelessCover(tileEntity, side);
    }
}
