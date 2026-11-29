package com.futa_gtnh.ae2;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;

import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidStack;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import appeng.api.config.Actionable;
import appeng.api.config.PowerMultiplier;
import appeng.api.networking.energy.IEnergySource;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.data.IAEFluidStack;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.IItemList;
import cpw.mods.fml.common.registry.GameRegistry;

/**
 * Support code for the GregTech stocking input bus hooks (see {@code MixinGtStockingBus}).
 *
 * <p>
 * The bus plans a recipe against a <em>simulated</em> extraction and only pulls the consumed items from the network
 * afterwards. When the real pull comes back short the machine shuts down and the items that were already pulled are
 * thrown away. The simulation knows nothing about AE power, so a subnet whose energy buffer is smaller than the
 * request (or a source that is counted twice) trips this regularly. The hooks do three things:
 * <ol>
 * <li>cap the simulated amount to what the grid can pay for in power;</li>
 * <li>log every short pull with the numbers needed to tell the causes apart;</li>
 * <li>give the items already pulled back to the network when the check aborted.</li>
 * </ol>
 * Set {@code -Dfutagtnh.stockingBusGuard=false} to switch the behaviour changes off (the log stays).
 */
public final class StockingBusGuard {

    private static final Logger LOG = LogManager.getLogger("futa_gtnh");

    /** Far more than any real request; the simulation returns {@code min(available, request)}. */
    private static final double PROBE_POWER = 1.0e15;

    private static final long LOG_INTERVAL_MS = 5_000L;

    private static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("futagtnh.stockingBusGuard"));

    private static final ThreadLocal<Boolean> IN_RECIPE_CHECK = new ThreadLocal<>();

    private StockingBusGuard() {}

    public static boolean enabled() {
        return ENABLED;
    }

    public static void enterRecipeCheck() {
        IN_RECIPE_CHECK.set(Boolean.TRUE);
    }

    public static void leaveRecipeCheck() {
        IN_RECIPE_CHECK.remove();
    }

    /**
     * True only while {@code MTEMultiBlockBase.checkRecipe()} is on the stack. Only there does a failed bus pull mean
     * the recipe really did not start; fuel-burning machines call the same hooks while already producing, so refunding
     * there could duplicate.
     */
    public static boolean inRecipeCheck() {
        return IN_RECIPE_CHECK.get() != null;
    }

    /**
     * The most items of one kind that the grid can pay the extraction power for right now, the same figure
     * {@code Platform.poweredExtraction} uses. {@code Long.MAX_VALUE} when the grid cannot be queried.
     */
    public static long affordableItems(IEnergySource energy, int amountPerUnit) {
        if (energy == null) return Long.MAX_VALUE;
        double power = energy.extractAEPower(PROBE_POWER, Actionable.SIMULATE, PowerMultiplier.CONFIG);
        double items = power * Math.max(1, amountPerUnit) + 0.9;
        return items >= Long.MAX_VALUE ? Long.MAX_VALUE : (long) items;
    }

    /**
     * True when ProgrammableHatches (or anything else exposing {@code IMEHatchOverrided}) has replaced this bus's
     * extraction source; the guard then neither caps nor refunds, because the items do not come from the AE network.
     * Unknown or failing overrides count as overridden.
     */
    public static boolean externallyOverridden(Object bus) {
        Method override = OVERRIDE.get(bus.getClass());
        if (override == null) return false;
        try {
            return Boolean.TRUE.equals(override.invoke(bus));
        } catch (Throwable error) {
            return true;
        }
    }

    private static final ClassValue<Method> OVERRIDE = new ClassValue<Method>() {

        @Override
        protected Method computeValue(Class<?> type) {
            for (Class<?> c = type; c != null; c = c.getSuperclass()) {
                for (Class<?> iface : c.getInterfaces()) {
                    if (!iface.getName()
                        .endsWith(".IMEHatchOverrided")) continue;
                    try {
                        return iface.getMethod("override");
                    } catch (NoSuchMethodException ignored) {
                        return null;
                    }
                }
            }
            return null;
        }
    };

    /**
     * A view of the network that records every item taken out with a real ({@code MODULATE}) extraction and otherwise
     * forwards untouched. A dynamic proxy keeps it independent of the AE2 interface's exact method set.
     */
    public static IMEMonitor<IAEItemStack> recordingMonitor(final IMEMonitor<IAEItemStack> real,
        final List<IAEItemStack> taken) {
        return recordingMonitorProxy(real, taken);
    }

    /** 流体存储输入仓专用的录制代理，记录所有 {@code MODULATE} 真实抽取的流体以便短抽停机时回滚。 */
    public static IMEMonitor<IAEFluidStack> recordingFluidMonitor(final IMEMonitor<IAEFluidStack> real,
        final List<IAEFluidStack> taken) {
        return recordingMonitorProxy(real, taken);
    }

    @SuppressWarnings("unchecked")
    private static <T extends IAEStack<T>> IMEMonitor<T> recordingMonitorProxy(final IMEMonitor<T> real,
        final List<T> taken) {
        return (IMEMonitor<T>) Proxy.newProxyInstance(
            IMEMonitor.class.getClassLoader(),
            new Class<?>[] { IMEMonitor.class },
            new InvocationHandler() {

                @Override
                public Object invoke(Object self, Method method, Object[] args) throws Throwable {
                    Object result;
                    try {
                        result = method.invoke(real, args);
                    } catch (InvocationTargetException error) {
                        throw error.getCause();
                    }
                    if (result instanceof IAEStack && args != null
                        && args.length == 3
                        && args[1] == Actionable.MODULATE
                        && method.getName()
                            .equals("extractItems")) {
                        taken.add(((T) result).copy());
                    }
                    return result;
                }
            });
    }

    /** Rate limiter shared by one bus; returns the new timestamp, or {@code lastLogMs} when logging is suppressed. */
    public static long logShortPull(long lastLogMs, String where, IEnergySource energy, long planned, long pulled) {
        long now = System.currentTimeMillis();
        if (now - lastLogMs < LOG_INTERVAL_MS) return lastLogMs;
        double powerForPlan = energy == null ? -1
            : energy.extractAEPower(planned, Actionable.SIMULATE, PowerMultiplier.CONFIG);
        LOG.warn(
            "Stocking bus short pull at {}: planned={} pulled={} powerAvailableForPlanned={} (needs {})",
            where,
            planned,
            pulled,
            powerForPlan,
            planned);
        return now;
    }

    /** 流体存储输入仓短抽限频汇总日志。 */
    public static long logFluidShortPull(long lastLogMs, String where, IEnergySource energy, long plannedMb,
        long pulledMb, int amountPerUnit) {
        long now = System.currentTimeMillis();
        if (now - lastLogMs < LOG_INTERVAL_MS) return lastLogMs;
        double powerNeeded = Math.ceil((double) plannedMb / Math.max(1, amountPerUnit));
        double powerForPlan = energy == null ? -1
            : energy.extractAEPower(powerNeeded, Actionable.SIMULATE, PowerMultiplier.CONFIG);
        LOG.warn(
            "Stocking hatch short pull at {}: plannedMb={} pulledMb={} powerAvailableForPlanned={} (needs {})",
            where,
            plannedMb,
            pulledMb,
            powerForPlan,
            powerNeeded);
        return now;
    }

    /**
     * One line per slot that was part of a failed pull: what the check was told, what it asked for, what came out and
     * what the network says now. {@code simNow} far above {@code listed} means a source is counted more than once;
     * {@code simNow} close to {@code listed} but below {@code consumed} means the network really holds less than the
     * simulation promised. Never throws: this is diagnostics on a path that already failed.
     */
    public static void logSlot(String where, ItemStack config, int simulatedAtCheck, long consumed, long pulled,
        IMEMonitor<IAEItemStack> network, IAEItemStack kind, BaseActionSource source) {
        logSlotInternal("bus", where, describe(config), simulatedAtCheck, consumed, pulled, network, kind, source);
    }

    /** 流体存储输入仓单槽诊断日志，格式与物品总线对齐以便对照排查重复路径或缺料问题。 */
    public static void logFluidSlot(String where, FluidStack config, int simulatedAtCheck, long consumed, long pulled,
        IMEMonitor<IAEFluidStack> network, IAEFluidStack kind, BaseActionSource source) {
        logSlotInternal(
            "hatch",
            where,
            describeFluid(config),
            simulatedAtCheck,
            consumed,
            pulled,
            network,
            kind,
            source);
    }

    private static <T extends IAEStack<T>> void logSlotInternal(String kindLabel, String where, String targetDesc,
        int simulatedAtCheck, long consumed, long pulled, IMEMonitor<T> network, T kind, BaseActionSource source) {
        try {
            T probe = kind.copy();
            probe.setStackSize(Integer.MAX_VALUE);
            T simulated = network.extractItems(probe, Actionable.SIMULATE, source);
            long simNow = simulated == null ? 0 : simulated.getStackSize();
            long listed = -1;
            IItemList<T> list = network.getStorageList();
            if (list != null) {
                T entry = list.findPrecise(kind);
                listed = entry == null ? 0 : entry.getStackSize();
            }
            LOG.warn(
                "Stocking {} {} slot {}={} simulatedAtCheck={} consumed={} pulled={} simulatedNow={} networkListNow={}",
                kindLabel,
                where,
                "bus".equals(kindLabel) ? "item" : "fluid",
                targetDesc,
                simulatedAtCheck,
                consumed,
                pulled,
                simNow,
                listed);
        } catch (RuntimeException error) {
            LOG.warn("Stocking {} {} slot diagnostics failed: {}", kindLabel, where, error.toString());
        }
    }

    private static String describe(ItemStack stack) {
        if (stack == null || stack.getItem() == null) return "?";
        GameRegistry.UniqueIdentifier id = GameRegistry.findUniqueIdentifierFor(stack.getItem());
        return (id == null ? stack.getUnlocalizedName() : id.toString()) + "@"
            + stack.getItemDamage()
            + (stack.hasTagCompound() ? "+nbt" : "");
    }

    private static String describeFluid(FluidStack stack) {
        if (stack == null || stack.getFluid() == null) return "?";
        return stack.getFluid()
            .getName() + (stack.tag != null ? "+nbt" : "");
    }

    public static void logRefund(String where, int stacks, long items, long leftover, boolean refunded) {
        if (refunded) {
            LOG.warn(
                "Stocking bus at {} returned {} item(s) in {} stack(s) to the network after the recipe check aborted ({} did not fit)",
                where,
                items,
                stacks,
                leftover);
        } else {
            LOG.warn(
                "Stocking bus at {} lost {} item(s): the shortfall happened outside a recipe check, nothing was refunded",
                where,
                items);
        }
    }

    /** 流体存储输入仓短抽停机后退回（或未退回）流体的日志。 */
    public static void logFluidRefund(String where, int stacks, long mb, long leftoverMb, boolean refunded) {
        if (refunded) {
            LOG.warn(
                "Stocking hatch at {} returned {} mB in {} fluid stack(s) to the network after the recipe check aborted ({} mB did not fit)",
                where,
                mb,
                stacks,
                leftoverMb);
        } else {
            LOG.warn(
                "Stocking hatch at {} lost {} mB: the shortfall happened outside a recipe check, nothing was refunded",
                where,
                mb);
        }
    }
}
