package com.futa_gtnh.me;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import net.minecraft.launchwrapper.Launch;
import net.minecraftforge.common.util.ForgeDirection;

import com.futa_gtnh.FutaGtnhMod;

import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.common.covers.Cover;

/**
 * Matter Manipulator 替换模式（Exchange）下重新校准 GTSWN 无线能源/发电机覆盖板。
 *
 * <p>
 * 全程通过反射访问 GTSWN 类，不产生编译期强依赖，保证未安装 GTSWN 或 MM 时可正常加载。
 */
public final class GtswnMmExchangeCompat {

    private static final String ENERGY_COVER_CLASS = "com.miaokatze.gtswn.common.covers.GTswn_Cover_EnergyWireless";
    private static final String DYNAMO_COVER_CLASS = "com.miaokatze.gtswn.common.covers.GTswn_Cover_DynamoWireless";
    private static final String BASE_COVER_CLASS = "com.miaokatze.gtswn.common.covers.GTswnCoverWirelessBase";
    private static final String LASER_UTIL_CLASS = "com.miaokatze.gtswn.common.util.LaserHatchUtil";

    private static volatile boolean initialized;
    private static volatile boolean available;

    private static Class<?> energyCoverClass;
    private static Class<?> dynamoCoverClass;
    private static Method energyConfigureMethod;
    private static Method dynamoConfigureMethod;
    private static Field dynamoAmperageConfiguredField;
    private static Field dynamoAmperageField;
    private static Method registerNodeMethod;
    private static Method isLaserHatchMethod;
    private static Method getLaserVoltageMethod;
    private static Method getLaserAmperageMethod;

    private GtswnMmExchangeCompat() {}

    /** 由 {@code MixinMmGtswnExchangeCover} 实现，用于在 {@code GTAnalysisResult.clone()} 时传递迁移标记。 */
    public interface MigratedMarker {

        boolean futa$isMigrated();

        void futa$setMigrated(boolean migrated);
    }

    /**
     * 若目标方块的指定面贴有 GTSWN 无线能源/发电机覆盖板，则按新仓的额定电压/安培重校准并重新注册到无线节点索引。
     */
    public static void recalibrateIfWirelessCover(IGregTechTileEntity tileEntity, ForgeDirection side) {
        if (tileEntity == null || side == null) return;
        Cover cover = tileEntity.getCoverAtSide(side);
        if (cover == null || !ensureReflection()) return;

        try {
            if (energyCoverClass.isInstance(cover)) {
                recalibrateEnergyCover(tileEntity, cover);
            } else if (dynamoCoverClass != null && dynamoCoverClass.isInstance(cover)) {
                recalibrateDynamoCover(tileEntity, cover);
            }
        } catch (Throwable error) {
            FutaGtnhMod.LOG.warn("MM 替换模式重校准 GTSWN 无线覆盖板失败", error);
        }
    }

    private static void recalibrateEnergyCover(IGregTechTileEntity tileEntity, Cover cover) throws Exception {
        if (!(tileEntity instanceof BaseMetaTileEntity)) return;
        BaseMetaTileEntity bmte = (BaseMetaTileEntity) tileEntity;
        IMetaTileEntity mte = bmte.getMetaTileEntity();

        long rawVoltage;
        long rawAmperage;
        if (mte != null && isLaserHatchMethod != null && Boolean.TRUE.equals(isLaserHatchMethod.invoke(null, mte))) {
            rawVoltage = ((Number) getLaserVoltageMethod.invoke(null, mte)).longValue();
            rawAmperage = ((Number) getLaserAmperageMethod.invoke(null, mte)).longValue();
        } else {
            rawVoltage = bmte.getInputVoltage();
            rawAmperage = bmte.getInputAmperage();
        }

        if (rawVoltage <= 0L || rawAmperage <= 0L) return;

        int newVoltage = (int) Math.min(Integer.MAX_VALUE, rawVoltage);
        int newAmperage = (int) Math.min(Integer.MAX_VALUE, rawAmperage);
        energyConfigureMethod.invoke(cover, newVoltage, newAmperage);
        registerNodeMethod.invoke(cover);
        tileEntity.markDirty();
    }

    private static void recalibrateDynamoCover(IGregTechTileEntity tileEntity, Cover cover) throws Exception {
        if (dynamoAmperageConfiguredField != null) {
            dynamoAmperageConfiguredField.setBoolean(cover, false);
        }
        if (dynamoAmperageField != null) {
            dynamoAmperageField.setDouble(cover, 0.0D);
        }
        if (dynamoConfigureMethod != null) {
            dynamoConfigureMethod.invoke(cover);
        }
        registerNodeMethod.invoke(cover);
        tileEntity.markDirty();
    }

    private static boolean ensureReflection() {
        if (initialized) return available;
        synchronized (GtswnMmExchangeCompat.class) {
            if (initialized) return available;
            try {
                ClassLoader loader = Launch.classLoader != null ? Launch.classLoader
                    : GtswnMmExchangeCompat.class.getClassLoader();
                energyCoverClass = Class.forName(ENERGY_COVER_CLASS, false, loader);
                Class<?> baseCoverClass = Class.forName(BASE_COVER_CLASS, false, loader);
                energyConfigureMethod = energyCoverClass.getMethod("configure", int.class, int.class);
                registerNodeMethod = baseCoverClass.getMethod("registerIntoNodeIndex");

                try {
                    dynamoCoverClass = Class.forName(DYNAMO_COVER_CLASS, false, loader);
                    dynamoConfigureMethod = dynamoCoverClass.getMethod("configure");
                    dynamoAmperageConfiguredField = findDeclaredField(dynamoCoverClass, "amperageConfigured");
                    dynamoAmperageField = findDeclaredField(dynamoCoverClass, "amperage");
                } catch (Throwable ignored) {
                    dynamoCoverClass = null;
                }

                try {
                    Class<?> laserUtilClass = Class.forName(LASER_UTIL_CLASS, false, loader);
                    isLaserHatchMethod = laserUtilClass.getMethod("isLaserHatch", IMetaTileEntity.class);
                    getLaserVoltageMethod = laserUtilClass.getMethod("getLaserVoltage", IMetaTileEntity.class);
                    getLaserAmperageMethod = laserUtilClass.getMethod("getLaserAmperage", IMetaTileEntity.class);
                } catch (Throwable ignored) {
                    isLaserHatchMethod = null;
                    getLaserVoltageMethod = null;
                    getLaserAmperageMethod = null;
                }

                available = true;
            } catch (Throwable error) {
                FutaGtnhMod.LOG.warn("无法解析 GTSWN 无线覆盖板反射句柄，MM 替换重校准已停用", error);
                available = false;
            } finally {
                initialized = true;
            }
            return available;
        }
    }

    private static Field findDeclaredField(Class<?> owner, String name) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
