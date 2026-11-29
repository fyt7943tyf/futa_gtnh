package com.futa_gtnh.mixins;

import java.util.ArrayList;
import java.util.List;

import net.minecraftforge.fluids.FluidStack;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.futa_gtnh.ae2.StockingBusGuard;

import appeng.api.config.Actionable;
import appeng.api.networking.energy.IEnergyGrid;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.data.IAEFluidStack;
import appeng.me.GridAccessException;
import appeng.me.helpers.AENetworkProxy;
import appeng.util.item.AEFluidStack;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;
import gregtech.api.recipe.check.CheckRecipeResult;
import gregtech.common.tileentities.machines.MTEHatchInputME;

/**
 * 流体存储输入仓（{@link MTEHatchInputME}）保护：与 {@link MixinGtStockingBus} 对应。
 *
 * <p>
 * 防止网络缺电或重复路径导致模拟阶段承诺过多流体，在 {@code endRecipeProcessing} 实抽短缺停机时丢料，并补充限频诊断日志。
 * 注意：{@code MTEHatchInputME.endRecipeProcessing} 会先覆盖 {@code slot.extractedAmount} 再抽取，因此必须在 HEAD 快照各槽需求量。
 */
@Mixin(value = MTEHatchInputME.class, priority = 2000, remap = false)
public abstract class MixinGtStockingHatch {

    @Shadow
    protected boolean processingRecipe;

    @Shadow
    @Final
    protected MTEHatchInputME.Slot[] slots;

    @Shadow
    public abstract AENetworkProxy getProxy();

    @Shadow
    protected abstract BaseActionSource getRequestSource();

    @Unique
    private List<IAEFluidStack> futa$pulled;

    @Unique
    private long futa$planned;

    @Unique
    private long futa$affordable;

    @Unique
    private boolean futa$capReady;

    @Unique
    private int futa$amountPerUnit = 1000;

    @Unique
    private boolean futa$skip;

    @Unique
    private long futa$lastLogMs;

    @Unique
    private int[] futa$slotSimulated;

    @Unique
    private int[] futa$slotConsumed;

    @Inject(method = "startRecipeProcessing", at = @At("HEAD"), require = 0, remap = false)
    private void futa$resetCap(CallbackInfo ci) {
        futa$capReady = false;
        futa$skip = StockingBusGuard.externallyOverridden(this);
    }

    @Inject(method = "updateInformationSlot", at = @At("RETURN"), require = 0, remap = false)
    private void futa$capSimulatedAmount(int index, CallbackInfo ci) {
        if (!processingRecipe || futa$skip || !StockingBusGuard.enabled()) return;
        if (index < 0 || index >= slots.length) return;
        MTEHatchInputME.Slot slot = slots[index];
        if (slot == null || slot.extracted == null || slot.extractedAmount <= 0) return;

        if (!futa$capReady) {
            FluidStack ref = slot.config != null ? slot.config : slot.extracted;
            IAEFluidStack sample = AEFluidStack.create(ref);
            if (sample == null) return;
            int unit = sample.getAmountPerUnit();
            try {
                IEnergyGrid energy = getProxy().getEnergy();
                futa$amountPerUnit = Math.max(1, unit);
                futa$affordable = StockingBusGuard.affordableItems(energy, futa$amountPerUnit);
                futa$capReady = true;
            } catch (GridAccessException e) {
                return;
            }
        }

        if (slot.extractedAmount <= futa$affordable) return;
        if (futa$affordable <= 0) {
            slot.resetExtracted();
        } else {
            int capped = (int) Math.min(Integer.MAX_VALUE, futa$affordable);
            slot.extractedAmount = capped;
            slot.extracted.amount = capped;
        }
    }

    @Inject(method = "endRecipeProcessing", at = @At("HEAD"), require = 0, remap = false)
    private void futa$beginPull(MTEMultiBlockBase controller, CallbackInfoReturnable<CheckRecipeResult> cir) {
        futa$pulled = null;
        futa$planned = 0;
        if (futa$skip) {
            futa$slotSimulated = null;
            futa$slotConsumed = null;
            return;
        }
        int[] sim = futa$slotSimulated;
        int[] con = futa$slotConsumed;
        if (sim == null || sim.length != slots.length) {
            sim = new int[slots.length];
            con = new int[slots.length];
            futa$slotSimulated = sim;
            futa$slotConsumed = con;
        }
        for (int i = 0; i < slots.length; i++) {
            MTEHatchInputME.Slot slot = slots[i];
            if (slot == null || slot.extracted == null || slot.extractedAmount == 0) {
                sim[i] = 0;
                con[i] = 0;
                continue;
            }
            int toExtract = slot.extractedAmount - slot.extracted.amount;
            sim[i] = slot.extractedAmount;
            con[i] = Math.max(0, toExtract);
            if (toExtract > 0) {
                futa$planned += toExtract;
                IAEFluidStack sample = AEFluidStack.create(slot.config != null ? slot.config : slot.extracted);
                if (sample != null) futa$amountPerUnit = Math.max(1, sample.getAmountPerUnit());
            }
        }
    }

    @Redirect(
        method = "endRecipeProcessing",
        at = @At(
            value = "INVOKE",
            target = "Lappeng/api/networking/storage/IStorageGrid;getFluidInventory()Lappeng/api/storage/IMEMonitor;"),
        require = 0,
        remap = false)
    private IMEMonitor<IAEFluidStack> futa$recordPulls(IStorageGrid grid) {
        IMEMonitor<IAEFluidStack> network = grid.getFluidInventory();
        if (futa$skip || !StockingBusGuard.enabled()) return network;
        futa$pulled = new ArrayList<>();
        return StockingBusGuard.recordingFluidMonitor(network, futa$pulled);
    }

    @Inject(method = "endRecipeProcessing", at = @At("RETURN"), require = 0, remap = false)
    private void futa$refundPulled(MTEMultiBlockBase controller, CallbackInfoReturnable<CheckRecipeResult> cir) {
        List<IAEFluidStack> pulled = futa$pulled;
        long planned = futa$planned;
        int unit = futa$amountPerUnit;
        int[] sim = futa$slotSimulated;
        int[] con = futa$slotConsumed;
        futa$pulled = null;
        futa$planned = 0;
        CheckRecipeResult result = cir.getReturnValue();
        if (pulled == null || result == null || result.wasSuccessful()) return;

        long mb = 0;
        for (IAEFluidStack stack : pulled) mb += stack.getStackSize();

        IEnergyGrid energy = null;
        try {
            energy = getProxy().getEnergy();
        } catch (GridAccessException ignored) {
            // 缺电数值无法获取时仍保留短抽与回滚诊断
        }
        long previousLogMs = futa$lastLogMs;
        futa$lastLogMs = StockingBusGuard.logFluidShortPull(futa$lastLogMs, futa$where(), energy, planned, mb, unit);
        boolean diagnose = futa$lastLogMs != previousLogMs;

        boolean refund = StockingBusGuard.enabled() && !pulled.isEmpty();
        if (refund && !StockingBusGuard.inRecipeCheck()) {
            StockingBusGuard.logFluidRefund(futa$where(), pulled.size(), mb, 0, false);
            refund = false;
        }
        if (!refund && !diagnose) return;

        IMEMonitor<IAEFluidStack> network;
        try {
            network = getProxy().getStorage()
                .getFluidInventory();
        } catch (GridAccessException e) {
            if (refund) StockingBusGuard.logFluidRefund(futa$where(), pulled.size(), mb, mb, true);
            return;
        }
        BaseActionSource source = getRequestSource();

        if (refund) {
            long leftover = 0;
            for (IAEFluidStack stack : pulled) {
                IAEFluidStack rest = network.injectItems(stack, Actionable.MODULATE, source);
                if (rest != null) leftover += rest.getStackSize();
            }
            StockingBusGuard.logFluidRefund(futa$where(), pulled.size(), mb, leftover, true);
        }

        if (diagnose && sim != null && con != null) {
            String where = futa$where();
            int len = Math.min(slots.length, con.length);
            for (int i = 0; i < len; i++) {
                int toExtract = con[i];
                if (toExtract <= 0) continue;
                MTEHatchInputME.Slot slot = slots[i];
                if (slot == null) continue;
                FluidStack ref = slot.config != null ? slot.config : slot.extracted;
                IAEFluidStack kind = AEFluidStack.create(ref);
                if (kind == null) continue;
                long got = 0;
                for (IAEFluidStack stack : pulled) if (stack.isSameType(kind)) got += stack.getStackSize();
                StockingBusGuard.logFluidSlot(where, ref, sim[i], toExtract, got, network, kind, source);
            }
        }
    }

    @Unique
    private String futa$where() {
        IGregTechTileEntity tile = ((MTEHatchInputME) (Object) this).getBaseMetaTileEntity();
        if (tile == null) return "unknown";
        return "dim " + tile.getWorld().provider.dimensionId
            + " ("
            + tile.getXCoord()
            + ", "
            + tile.getYCoord()
            + ", "
            + tile.getZCoord()
            + ")";
    }
}
