package com.futa_gtnh.spacecenter;

import static gregtech.api.recipe.RecipeMaps.assemblerRecipes;

import net.minecraft.block.Block;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidStack;

import com.futa_gtnh.Config;
import com.futa_gtnh.FutaGtnhMod;
import com.futa_gtnh.block.BlockSpaceCenterPart;

import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.registry.GameRegistry;
import gregtech.api.GregTechAPI;
import gregtech.api.enums.GTValues;
import gregtech.api.enums.ItemList;
import gregtech.api.enums.Materials;
import gregtech.api.enums.OrePrefixes;
import gregtech.api.enums.TierEU;

/** 注册深空采矿指挥中心：兼容保留旧结构方块 ID + 控制器 MTE + 星球种子捕获 + UV 组装机配方。 */
public final class SpaceCenterRegistration {

    /** Galacticraft 的 modid。 */
    public static final String GC_MOD_ID = "GalacticraftCore";

    private static BlockSpaceCenterPart partBlock;
    private static MTESpaceMiningCenter controller;

    private SpaceCenterRegistration() {}

    /**
     * Galacticraft 是否在场。整个功能组唯一的门。
     *
     * <p>
     * <b>这个门必须放在不引用任何 {@code micdoodle8.*} 类型的类里。</b>
     */
    public static boolean isGalacticraftPresent() {
        return Loader.isModLoaded(GC_MOD_ID);
    }

    /** 功能组是否启用：配置开关 + Galacticraft 在场。 */
    public static boolean isEnabled() {
        return Config.enableSpaceMiningCenter && isGalacticraftPresent();
    }

    /**
     * preInit：保留旧版 {@link BlockSpaceCenterPart} 注册以保证既有存档不报缺失方块 ID 警告；
     * 新结构全由 GTNH 原生方块搭成，不再为其提供合成配方。
     */
    public static void registerBlocks() {
        if (!isEnabled()) return;
        partBlock = new BlockSpaceCenterPart();
        GameRegistry.registerBlock(partBlock, BlockSpaceCenterPart.NAME);
    }

    /** postInit：MTE 注册（构造即写入 GregTechAPI.METATILEENTITIES，仓库既有范式）。 */
    public static void register() {
        if (!Config.enableSpaceMiningCenter) return;
        if (!isGalacticraftPresent()) {
            FutaGtnhMod.LOG.info("没有检测到 Galacticraft，跳过深空采矿指挥中心的注册");
            return;
        }
        int id = Config.spaceMiningCenterMetaTileId;
        if (id < 1 || id >= GregTechAPI.METATILEENTITIES.length || GregTechAPI.METATILEENTITIES[id] != null) {
            throw new IllegalStateException(
                "Space mining center MTE ID conflict: " + id
                    + "; check spaceMiningCenterMetaTileId in futa_gtnh.cfg before starting the world");
        }
        controller = new MTESpaceMiningCenter(
            id,
            "futa_gtnh.space_mining_center.uv",
            "Deep Space Mining Command Center");
        PlanetSeeds.register();
        FutaGtnhMod.LOG.info("已注册深空采矿指挥中心（7x7x8 GT 原生多方块 + 虚拟采矿/钻机）");
    }

    public static void addCraftingRecipe() {
        if (controller == null || !Config.enableRecipe) return;

        ItemStack hull = ItemList.Hull_UV.get(1);
        ItemStack oreDrill = ItemList.OreDrill4.get(1);
        ItemStack oilDrill = ItemList.OilDrill4.get(1);
        ItemStack emitter = ItemList.Emitter_UV.get(4);
        ItemStack sensor = ItemList.Sensor_UV.get(4);
        ItemStack fieldGen = ItemList.Field_Generator_UV.get(2);
        ItemStack casing = ItemList.Casing_MiningOsmiridium.get(8);
        Object circuit = OrePrefixes.circuit.get(Materials.UV);
        FluidStack solder = Materials.SolderingAlloy.getMolten(144 * 16);

        if (hull == null || oreDrill == null
            || oilDrill == null
            || emitter == null
            || sensor == null
            || fieldGen == null
            || casing == null
            || circuit == null
            || solder == null) {
            FutaGtnhMod.LOG.warn("深空采矿指挥中心：缺少 UV 级材料或组装机原料，控制器配方未注册");
            return;
        }

        GTValues.RA.stdBuilder()
            .itemInputs(hull, oreDrill, oilDrill, emitter, sensor, fieldGen, new Object[] { circuit, 4 }, casing)
            .itemOutputs(controller.getStackForm(1))
            .fluidInputs(solder)
            .duration(30 * 20)
            .eut(TierEU.RECIPE_UV)
            .addTo(assemblerRecipes);
    }

    /** @return 兼容保留的旧结构方块；未启用时 null。 */
    public static Block partBlockOrNull() {
        return partBlock;
    }
}
