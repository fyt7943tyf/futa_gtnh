package com.futa_gtnh.spacecenter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import net.minecraft.world.World;
import net.minecraftforge.common.DimensionManager;

import gregtech.GTLoggers;
import gregtech.GTMod;
import gregtech.api.objects.GTUOFluid;
import gregtech.common.WorldgenGTOreLayer;
import gtneioreplugin.util.DimensionHelper;

/**
 * 星球注册表：把「Galacticraft 天体 × GT 矿脉/油田数据 × GT NEI Ore Plugin 维度元数据」
 * 拼成深空采矿指挥中心可用的星球列表。
 */
public final class PlanetRegistry {

    /** 一个可远程开采的星球。 */
    public static final class PlanetInfo {

        /** GT 维度键（= GC 天体 name，如 "moon"），矿脉/油田查询都用它。 */
        public final String dimName;
        /** GT NEI Ore Plugin 缩写（如 "Mo"），用于匹配 {@code ItemDimensionDisplay}；未知则为 ""。 */
        public final String abbr;
        /** {@link DimensionHelper#ALL_DISPLAYED_NAMES} 下标，-1 = 不在表内。 */
        public final int dimHelperIndex;
        /** 数字维度 id（Galacticraft 注册值，如月球 -28）。 */
        public final int dimensionId;
        /** 到达所需火箭等级。 */
        public final int tierRequirement;
        /** 该星球允许生成的 GT 矿脉（运行时配置生效后的列表）。 */
        public final List<WorldgenGTOreLayer> veins;
        /** 该星球可钻的地下流体（GT 油田配置，按权重降序）。 */
        public final List<GTUOFluid> fluids;
        /** GUI 列表排序用的稳定 id。 */
        public final int index;

        PlanetInfo(String dimName, String abbr, int dimHelperIndex, int dimensionId, int tierRequirement,
            List<WorldgenGTOreLayer> veins, List<GTUOFluid> fluids, int index) {
            this.dimName = dimName;
            this.abbr = abbr;
            this.dimHelperIndex = dimHelperIndex;
            this.dimensionId = dimensionId;
            this.tierRequirement = tierRequirement;
            this.veins = Collections.unmodifiableList(veins);
            this.fluids = Collections.unmodifiableList(fluids);
            this.index = index;
        }

        public boolean hasVeins() {
            return !veins.isEmpty();
        }

        public boolean hasFluids() {
            return !fluids.isEmpty();
        }

        /** 该星球各矿脉的总权重（权重预览用）。 */
        public int totalVeinWeight() {
            int total = 0;
            for (WorldgenGTOreLayer vein : veins) total += vein.mWeight;
            return total;
        }
    }

    /** 油田按权重降序、同权重按注册名，保证「第 0 个 = 权重最大」在两端与重启后都成立。 */
    private static final Comparator<GTUOFluid> FLUID_ORDER = Comparator.comparingInt((GTUOFluid fluid) -> -fluid.Chance)
        .thenComparing(fluid -> fluid.Registry);

    private static volatile List<PlanetInfo> planets = null;

    private PlanetRegistry() {}

    /**
     * 服务端调用：Galacticraft 与 GT 世界生成注册完成后构建（首次使用时惰性构建）。
     * 顺序固定为「火箭等级 → 维度名」。
     */
    public static List<PlanetInfo> planets() {
        if (planets != null) return planets;
        synchronized (PlanetRegistry.class) {
            if (planets != null) return planets;
            List<PlanetInfo> result = new ArrayList<>();
            if (SpaceCenterRegistration.isGalacticraftPresent()) {
                List<GcCompat.BodyInfo> bodies = new ArrayList<>(GcCompat.listReachableBodies());
                bodies.sort(
                    Comparator.comparingInt((GcCompat.BodyInfo body) -> body.tierRequirement)
                        .thenComparing(body -> body.name));
                int index = 0;
                for (GcCompat.BodyInfo body : bodies) {
                    List<WorldgenGTOreLayer> veins = new ArrayList<>();
                    for (WorldgenGTOreLayer layer : WorldgenGTOreLayer.sList) {
                        if (layer.canGenerateIn(body.name)) veins.add(layer);
                    }
                    List<GTUOFluid> fluids = new ArrayList<>();
                    try {
                        gregtech.api.objects.GTUODimension uoDim = GTMod.proxy.mUndergroundOil
                            .GetDimension(body.dimensionId);
                        if (uoDim != null) {
                            for (GTUOFluid fluid : uoDim.getFluids()
                                .values()) {
                                if (fluid != null && fluid.getFluid() != null
                                    && fluid.Chance > 0
                                    && fluid.MaxAmount > 0) {
                                    fluids.add(fluid);
                                }
                            }
                        }
                    } catch (Throwable t) {
                        GTLoggers.GT_FML_LOGGER.debug("spacecenter: fluids lookup failed for {}", body.name, t);
                    }
                    fluids.sort(FLUID_ORDER);
                    if (veins.isEmpty() && fluids.isEmpty()) continue;

                    String abbr = resolveAbbr(body.name);
                    int helperIndex = abbr.isEmpty() ? -1 : DimensionHelper.ALL_DISPLAYED_NAMES.indexOf(abbr);
                    result.add(
                        new PlanetInfo(
                            body.name,
                            abbr,
                            helperIndex,
                            body.dimensionId,
                            body.tierRequirement,
                            veins,
                            fluids,
                            index));
                    index++;
                }
            }
            planets = result;
            return result;
        }
    }

    private static String resolveAbbr(String dimName) {
        if (dimName == null || dimName.isEmpty()) return "";
        String exact = DimensionHelper.INTERNAL_TO_ABBR.get(dimName);
        if (exact != null) return exact;
        for (Map.Entry<String, String> entry : DimensionHelper.INTERNAL_TO_ABBR.entrySet()) {
            if (entry.getKey()
                .equalsIgnoreCase(dimName)) {
                return entry.getValue();
            }
        }
        return "";
    }

    public static PlanetInfo byName(String dimName) {
        for (PlanetInfo info : planets()) {
            if (info.dimName.equals(dimName)) return info;
        }
        return null;
    }

    /** 尝试从已加载维度补抓种子。 */
    public static Long tryCaptureSeed(int dimensionId) {
        World world = DimensionManager.getWorld(dimensionId);
        if (world == null || world.isRemote) return null;
        return world.getSeed();
    }
}
