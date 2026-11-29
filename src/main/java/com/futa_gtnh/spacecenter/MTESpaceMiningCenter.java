package com.futa_gtnh.spacecenter;

import static com.futa_gtnh.spacecenter.SpaceCenterStructure.DEPTH_OFFSET;
import static com.futa_gtnh.spacecenter.SpaceCenterStructure.HORIZONTAL_OFFSET;
import static com.futa_gtnh.spacecenter.SpaceCenterStructure.PIECE_MAIN;
import static com.futa_gtnh.spacecenter.SpaceCenterStructure.VERTICAL_OFFSET;
import static gregtech.api.enums.HatchElement.Energy;
import static gregtech.api.enums.HatchElement.ExoticEnergy;
import static gregtech.api.enums.HatchElement.InputBus;
import static gregtech.api.enums.HatchElement.InputHatch;
import static gregtech.api.enums.HatchElement.Maintenance;
import static gregtech.api.enums.HatchElement.OutputBus;
import static gregtech.api.enums.HatchElement.OutputHatch;
import static gregtech.api.enums.Textures.BlockIcons.OVERLAY_FRONT_ORE_DRILL;
import static gregtech.api.enums.Textures.BlockIcons.OVERLAY_FRONT_ORE_DRILL_ACTIVE;
import static gregtech.api.enums.Textures.BlockIcons.OVERLAY_FRONT_ORE_DRILL_ACTIVE_GLOW;
import static gregtech.api.enums.Textures.BlockIcons.OVERLAY_FRONT_ORE_DRILL_GLOW;
import static gregtech.api.enums.Textures.BlockIcons.getCasingTextureForId;
import static gregtech.api.util.GTStructureUtility.buildHatchAdder;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import net.minecraft.entity.item.EntityItem;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.StatCollector;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;

import org.jetbrains.annotations.NotNull;

import com.futa_gtnh.Config;
import com.futa_gtnh.spacecenter.SpaceCenterMachine.OreChunk;
import com.gtnewhorizon.structurelib.alignment.constructable.ISurvivalConstructable;
import com.gtnewhorizon.structurelib.structure.IStructureDefinition;
import com.gtnewhorizon.structurelib.structure.ISurvivalBuildEnvironment;
import com.gtnewhorizon.structurelib.structure.StructureUtility;

import gregtech.api.casing.Casings;
import gregtech.api.enums.ItemList;
import gregtech.api.enums.Materials;
import gregtech.api.enums.OrePrefixes;
import gregtech.api.enums.SoundResource;
import gregtech.api.interfaces.IOreMaterial;
import gregtech.api.interfaces.ITexture;
import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.GregTechTileClientEvents;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import gregtech.api.objects.GTUOFluid;
import gregtech.api.objects.XSTR;
import gregtech.api.recipe.RecipeMaps;
import gregtech.api.recipe.check.CheckRecipeResult;
import gregtech.api.recipe.check.CheckRecipeResultRegistry;
import gregtech.api.recipe.check.SimpleCheckRecipeResult;
import gregtech.api.render.TextureFactory;
import gregtech.api.structure.error.StructureError;
import gregtech.api.util.GTModHandler;
import gregtech.api.util.GTRecipe;
import gregtech.api.util.GTStructureUtility;
import gregtech.api.util.GTUtility;
import gregtech.api.util.MultiblockTooltipBuilder;
import gregtech.common.gui.modularui.multiblock.base.MTEMultiBlockBaseGui;

/**
 * 「深空采矿指挥中心」：7×7×8 GT 原生多方块塔。
 *
 * <p>
 * 玩法流程：
 * <ol>
 * <li>向输入总线放入 1-4 级实体采矿场（{@code OreDrill1..4}）与流体钻机（{@code OilDrill1..4}），
 * 在 GUI 点击「导入机器」收入内部仓库；空闲机器可随时「导出空闲」安全退回输出总线；</li>
 * <li>在控制槽放入 Galacticraft X 级火箭作为星域通行证（不消耗）；</li>
 * <li>在星球列表选中星球、按星球配置已入库机器的部署台数与目标油田；</li>
 * <li>以所有可运行虚拟机的默认功耗之和运行（不可超频），每台每秒消耗润滑油（默认 1000mB），
 * 矿机按不重叠 18×18 螺旋扇区向外推进（首次下潜 64 根管道，之后不重复烧管道），
 * 钻机按当地油田上界产量×配置系数（默认 ×0.8）固定产出。</li>
 * </ol>
 */
public class MTESpaceMiningCenter extends MTEEnhancedMultiBlockBase<MTESpaceMiningCenter>
    implements ISurvivalConstructable, MachineHost {

    /** 全息同步特殊包：星球不在 DimensionHelper 图标表里时退回纯线框全息球。 */
    public static final byte HOLO_FALLBACK_SLOT = 126;

    /** 实体采矿机 ItemList 模板（下标 0..3 = T1..T4）。 */
    public static final ItemList[] MINER_ITEMS = { ItemList.OreDrill1, ItemList.OreDrill2, ItemList.OreDrill3,
        ItemList.OreDrill4 };
    /** 实体流体钻机 ItemList 模板（下标 0..3 = T1..T4）。 */
    public static final ItemList[] DRILLER_ITEMS = { ItemList.OilDrill1, ItemList.OilDrill2, ItemList.OilDrill3,
        ItemList.OilDrill4 };

    private static IStructureDefinition<MTESpaceMiningCenter> structureDefinition;

    /** 采矿管道（IC2 管道，与真实钻机同款判定）。 */
    private static final ItemStack MINING_PIPE = GTModHandler.getIC2Item("miningPipe", 0);

    /** 每个推进批次长度（tick）＝1 秒，也是润滑油扣款周期。 */
    private static final int BATCH_TICKS = 20;

    /** 每挖一个矿方块的钻井液消耗（mB，对齐真实采矿场）。 */
    private static final int DRILLING_FLUID_PER_ORE = 2000;

    /** 全息投影每换一颗星球隔多少个批次（30 批 = 30 秒）。 */
    private static final int HOLO_SWITCH_BATCHES = 30;

    // ------------------------------------------------------------------
    // 状态
    // ------------------------------------------------------------------

    /** 每星球配置：8 个计数（矿机1-4、钻机1-4）+ 钻机所选油田。 */
    public static final class PlanetConfig {

        public int[] miners = new int[4];
        public int[] drillers = new int[4];
        /** 选中油田的流体注册名；null = 未选（取该星球权重最大的流体）。 */
        public String fluidKey;

        public int total() {
            int sum = 0;
            for (int n : miners) sum += n;
            for (int n : drillers) sum += n;
            return sum;
        }
    }

    /** 内部仓库存储的实体采矿机台数（下标 0..3 = T1..T4）。 */
    private final int[] storedMiners = new int[4];
    /** 内部仓库存储的实体流体钻机台数（下标 0..3 = T1..T4）。 */
    private final int[] storedDrillers = new int[4];
    /** 每星球下一个未占用的 18×18 螺旋扇区编号。 */
    private final Map<String, Integer> planetNextSector = new HashMap<>();

    /** planet dimName -> config。 */
    private final Map<String, PlanetConfig> planetConfigs = new HashMap<>();
    /** 运行中的虚拟机器（与配置保持同步）。 */
    private final List<SpaceCenterMachine> machines = new ArrayList<>();
    /** 批次产物缓冲（物品）。 */
    private final List<ItemStack> itemBuffer = new ArrayList<>();
    /** 批次产物缓冲（流体注册名 -> mB）。 */
    private final Map<String, Integer> fluidBuffer = new HashMap<>();
    /** 虚拟机自己的随机源（打粉产出 1~4 倍）。 */
    private final XSTR machineRandom = new XSTR();

    /** 全息投影轮播计数（每批次 +1）。 */
    private int holoBatch;
    /** 同步给客户端的全息包：0 = 不显示，1..126 = DimensionHelper 下标 + 1，127 = 线框兜底。 */
    private byte holoPacket;
    /** 客户端收到的 DimensionHelper 下标（-1 = 不显示；126 = 线框兜底）。 */
    private int clientHoloIndex = -1;

    public MTESpaceMiningCenter(int aID, String aName, String aNameRegional) {
        super(aID, aName, aNameRegional);
    }

    public MTESpaceMiningCenter(String aName) {
        super(aName);
    }

    @Override
    public IMetaTileEntity newMetaEntity(IGregTechTileEntity aTileEntity) {
        return new MTESpaceMiningCenter(this.mName);
    }

    // ------------------------------------------------------------------
    // 结构（7×7×8 GT 原生方块）
    // ------------------------------------------------------------------

    @Override
    public IStructureDefinition<MTESpaceMiningCenter> getStructureDefinition() {
        if (structureDefinition == null) {
            structureDefinition = SpaceCenterStructure.build(MTESpaceMiningCenter::structureElement);
        }
        return structureDefinition;
    }

    private static com.gtnewhorizon.structurelib.structure.IStructureElement<MTESpaceMiningCenter> structureElement(
        SpaceCenterStructure.Kind kind) {
        switch (kind) {
            case CASING:
                return Casings.MiningOsmiridiumCasing.asElement();
            case HATCH_OR_CASING:
                return buildHatchAdder(MTESpaceMiningCenter.class)
                    .atLeast(Maintenance, InputBus, InputHatch, OutputBus, OutputHatch, Energy.or(ExoticEnergy))
                    .casingIndex(Casings.MiningOsmiridiumCasing.textureId)
                    .hint(1)
                    .buildAndChain(Casings.MiningOsmiridiumCasing.asElement());
            case COMPUTER:
                return Casings.ComputerCasing.asElement();
            case ADV_COMPUTER:
                return Casings.AdvancedComputerCasing.asElement();
            case COIL:
                return Casings.SuperconductingCoilBlock.asElement();
            case GLASS:
                return Casings.BorosilicateGlassAny.asElement();
            case FRAME:
                return GTStructureUtility.ofFrame(Materials.Osmiridium);
            case AIR:
                return StructureUtility.isAir();
            default:
                return null;
        }
    }

    @Override
    public void construct(ItemStack stackSize, boolean hintsOnly) {
        buildPiece(PIECE_MAIN, stackSize, hintsOnly, HORIZONTAL_OFFSET, VERTICAL_OFFSET, DEPTH_OFFSET);
    }

    @Override
    public int survivalConstruct(ItemStack stackSize, int elementBudget, ISurvivalBuildEnvironment env) {
        if (this.mMachine) return -1;
        return survivalBuildPiece(
            PIECE_MAIN,
            stackSize,
            HORIZONTAL_OFFSET,
            VERTICAL_OFFSET,
            DEPTH_OFFSET,
            Math.max(elementBudget, 500),
            env,
            false);
    }

    @Override
    public void checkMachine(IGregTechTileEntity aBaseMetaTileEntity, ItemStack aStack, List<StructureError> errors) {
        if (!checkPiece(PIECE_MAIN, HORIZONTAL_OFFSET, VERTICAL_OFFSET, DEPTH_OFFSET, errors)) return;
        checkHasAnyEnergy(errors);
        checkOneMaintenanceHatch(errors);
    }

    // ------------------------------------------------------------------
    // 实体机器仓库（导入 / 导出 / 破坏掉落）与虚拟机配置
    // ------------------------------------------------------------------

    public int storedCount(boolean isMiner, int tier) {
        int idx = SpaceCenterMachine.clamp(tier, 1, 4) - 1;
        return isMiner ? storedMiners[idx] : storedDrillers[idx];
    }

    public int deployedCount(boolean isMiner, int tier) {
        int idx = SpaceCenterMachine.clamp(tier, 1, 4) - 1;
        int sum = 0;
        for (PlanetConfig config : planetConfigs.values()) {
            sum += isMiner ? config.miners[idx] : config.drillers[idx];
        }
        return sum;
    }

    public int availableCount(boolean isMiner, int tier) {
        return Math.max(0, storedCount(isMiner, tier) - deployedCount(isMiner, tier));
    }

    public int totalStored() {
        int sum = 0;
        for (int i = 0; i < 4; i++) sum += storedMiners[i] + storedDrillers[i];
        return sum;
    }

    public int totalDeployed() {
        int sum = 0;
        for (PlanetConfig config : planetConfigs.values()) sum += config.total();
        return sum;
    }

    public int totalAvailable(boolean isMiner) {
        int sum = 0;
        for (int tier = 1; tier <= 4; tier++) sum += availableCount(isMiner, tier);
        return sum;
    }

    /** 从输入总线抽入 {@code OreDrill1..4} / {@code OilDrill1..4} 进内部仓库，返回本次导入台数。 */
    public int importMachinesFromInputBus() {
        IGregTechTileEntity base = getBaseMetaTileEntity();
        if (base == null || !base.isServerSide()) return 0;
        int limit = Math.max(8, Config.spaceCenterMaxMachines);
        int imported = 0;

        startRecipeProcessing();
        try {
            ArrayList<ItemStack> inputs = getStoredInputs();
            for (ItemStack stack : inputs) {
                if (stack == null || stack.stackSize <= 0) continue;
                int matchIdx = matchMachineTemplate(stack);
                if (matchIdx < 0) continue;
                boolean isMiner = matchIdx < 4;
                int tierIdx = matchIdx % 4;

                int count = stack.stackSize;
                for (int i = 0; i < count; i++) {
                    if (totalStored() >= limit) break;
                    if (!depleteInput(GTUtility.copyAmount(1, stack))) break;
                    if (isMiner) storedMiners[tierIdx]++;
                    else storedDrillers[tierIdx]++;
                    imported++;
                }
                if (totalStored() >= limit) break;
            }
        } finally {
            endRecipeProcessing();
        }
        if (imported > 0) markDirty();
        return imported;
    }

    private static int matchMachineTemplate(ItemStack stack) {
        for (int i = 0; i < 4; i++) {
            if (MINER_ITEMS[i].isStackEqual(stack, false, true)) return i;
        }
        for (int i = 0; i < 4; i++) {
            if (DRILLER_ITEMS[i].isStackEqual(stack, false, true)) return 4 + i;
        }
        return -1;
    }

    /** 把全部未部署的空闲机器安全导出到输出总线（{@link #addOutputAtomic} 成功才扣库存）。 */
    public int exportIdleMachines() {
        int exported = 0;
        for (int tier = 1; tier <= 4; tier++) {
            exported += exportIdleMachine(true, tier, true);
            exported += exportIdleMachine(false, tier, true);
        }
        return exported;
    }

    /** 导出指定类型与等级的空闲机器（1 台或全部空闲），输出总线满时立即停手不吞物品。 */
    public int exportIdleMachine(boolean isMiner, int tier, boolean all) {
        IGregTechTileEntity base = getBaseMetaTileEntity();
        if (base == null || !base.isServerSide()) return 0;
        int idx = SpaceCenterMachine.clamp(tier, 1, 4) - 1;
        int available = availableCount(isMiner, tier);
        if (available <= 0) return 0;

        ItemStack template = (isMiner ? MINER_ITEMS[idx] : DRILLER_ITEMS[idx]).get(1);
        if (template == null) return 0;

        int target = all ? available : 1;
        int exported = 0;
        for (int i = 0; i < target; i++) {
            ItemStack copy = template.copy();
            if (!addOutputAtomic(copy)) break;
            if (isMiner) storedMiners[idx]--;
            else storedDrillers[idx]--;
            exported++;
        }
        if (exported > 0) markDirty();
        return exported;
    }

    /** 拆除控制器时把内部仓库里的全部实体机器掉落在世界中。 */
    @Override
    public void onBlockDestroyed() {
        super.onBlockDestroyed();
        IGregTechTileEntity base = getBaseMetaTileEntity();
        if (base == null || !base.isServerSide()) return;
        World world = base.getWorld();
        if (world == null) return;
        for (int i = 0; i < 4; i++) {
            dropStoredStack(world, base, MINER_ITEMS[i], storedMiners[i]);
            storedMiners[i] = 0;
            dropStoredStack(world, base, DRILLER_ITEMS[i], storedDrillers[i]);
            storedDrillers[i] = 0;
        }
        planetConfigs.clear();
        machines.clear();
    }

    private static void dropStoredStack(World world, IGregTechTileEntity base, ItemList template, int count) {
        if (count <= 0) return;
        ItemStack baseStack = template.get(1);
        if (baseStack == null) return;
        int maxStack = Math.max(1, baseStack.getMaxStackSize());
        int remaining = count;
        while (remaining > 0) {
            int batch = Math.min(remaining, maxStack);
            ItemStack drop = GTUtility.copyAmount(batch, baseStack);
            EntityItem entity = new EntityItem(
                world,
                base.getXCoord() + 0.5D,
                base.getYCoord() + 0.5D,
                base.getZCoord() + 0.5D,
                drop);
            entity.delayBeforeCanPickup = 10;
            world.spawnEntityInWorld(entity);
            remaining -= batch;
        }
    }

    /** 配置读取（GUI 用）。 */
    public PlanetConfig configFor(String dimName, boolean create) {
        PlanetConfig config = planetConfigs.get(dimName);
        if (config == null && create) {
            config = new PlanetConfig();
            planetConfigs.put(dimName, config);
        }
        return config;
    }

    /** 按配置重建虚拟机列表；同（类型/等级/星球）的旧机器保留运行状态，新矿机分到全新不重叠扇区。 */
    public void reconcileMachines() {
        clampConfigsToStored();
        Map<String, List<SpaceCenterMachine>> pool = new HashMap<>();
        for (SpaceCenterMachine machine : machines) {
            pool.computeIfAbsent(machineKey(machine.type(), machine.tier, machine.planet), k -> new ArrayList<>())
                .add(machine);
        }
        List<SpaceCenterMachine> next = new ArrayList<>();
        for (PlanetRegistry.PlanetInfo planet : PlanetRegistry.planets()) {
            PlanetConfig config = planetConfigs.get(planet.dimName);
            if (config == null) continue;
            for (int tier = 1; tier <= 4; tier++) {
                for (int i = 0; i < config.miners[tier - 1]; i++) {
                    next.add(popOrCreate(pool, SpaceCenterMachine.Type.MINER, tier, planet.dimName));
                }
                for (int i = 0; i < config.drillers[tier - 1]; i++) {
                    next.add(popOrCreate(pool, SpaceCenterMachine.Type.DRILLER, tier, planet.dimName));
                }
            }
        }
        machines.clear();
        machines.addAll(next);
    }

    private void clampConfigsToStored() {
        for (int tierIdx = 0; tierIdx < 4; tierIdx++) {
            int capMiner = storedMiners[tierIdx];
            int capDriller = storedDrillers[tierIdx];
            int usedMiner = 0;
            int usedDriller = 0;
            for (PlanetRegistry.PlanetInfo planet : PlanetRegistry.planets()) {
                PlanetConfig config = planetConfigs.get(planet.dimName);
                if (config == null) continue;
                int m = Math.max(0, Math.min(config.miners[tierIdx], capMiner - usedMiner));
                config.miners[tierIdx] = m;
                usedMiner += m;

                int d = Math.max(0, Math.min(config.drillers[tierIdx], capDriller - usedDriller));
                config.drillers[tierIdx] = d;
                usedDriller += d;
            }
        }
    }

    private SpaceCenterMachine popOrCreate(Map<String, List<SpaceCenterMachine>> pool, SpaceCenterMachine.Type type,
        int tier, String planet) {
        List<SpaceCenterMachine> bucket = pool.get(machineKey(type, tier, planet));
        if (bucket != null && !bucket.isEmpty()) return bucket.remove(0);
        if (type == SpaceCenterMachine.Type.MINER) {
            return new SpaceCenterMiner(tier, planet, allocateNextSector(planet));
        }
        return new SpaceCenterDriller(tier, planet);
    }

    private static String machineKey(SpaceCenterMachine.Type type, int tier, String planet) {
        return type.ordinal() + "/" + tier + "/" + planet;
    }

    @Override
    public int allocateNextSector(String planet) {
        if (planet == null) return 0;
        Integer next = planetNextSector.get(planet);
        int assigned = next == null ? 0 : next;
        planetNextSector.put(planet, assigned + 1);
        return assigned;
    }

    /** 火箭等级（未放/非火箭 = -1）。 */
    public int rocketTier() {
        return GcCompat.rocketTierOf(getControllerSlot());
    }

    private boolean isRunnable(SpaceCenterMachine machine, int rocketTier) {
        return canOperate(PlanetRegistry.byName(machine.planet), rocketTier);
    }

    /** GUI 状态判定：给定火箭等级下这颗星球是否可以开工。 */
    public boolean canOperate(PlanetRegistry.PlanetInfo info, int rocketTier) {
        return info != null && rocketTier > 0 && info.tierRequirement <= rocketTier && planetSeed(info) != null;
    }

    /** 星球 seed（优先已加载/缓存维度，回落主世界种子）。 */
    private Long planetSeed(PlanetRegistry.PlanetInfo info) {
        return PlanetSeeds.seedOf(info.dimensionId);
    }

    /** GUI 里存的所选油田流体注册名（未选 = null）。 */
    public String selectedFluidKey(String dimName) {
        PlanetConfig config = configFor(dimName, false);
        return config == null ? null : config.fluidKey;
    }

    @Override
    public String drillingFluid(String planet) {
        PlanetRegistry.PlanetInfo info = PlanetRegistry.byName(planet);
        if (info == null || info.fluids.isEmpty()) return null;
        String selected = selectedFluidKey(planet);
        if (selected != null) {
            for (GTUOFluid fluid : info.fluids) {
                if (fluid.Registry.equals(selected)) return selected;
            }
        }
        return info.fluids.get(0).Registry;
    }

    // ------------------------------------------------------------------
    // MachineHost：虚拟机的资源口
    // ------------------------------------------------------------------

    @Override
    public OreChunk simulateChunk(String planet, int era, int chunkX, int chunkZ) {
        PlanetRegistry.PlanetInfo info = PlanetRegistry.byName(planet);
        if (info == null) return null;
        Long seed = planetSeed(info);
        if (seed == null) return null;
        return toOreChunk(VirtualVeinSim.simulateChunk(planet, seed, info.dimensionId, era, chunkX, chunkZ));
    }

    private static OreChunk toOreChunk(VirtualVeinSim.ChunkOre ore) {
        List<OreChunk.Entry> entries = new ArrayList<>();
        addEntries(entries, ore.veinBlocks, false);
        addEntries(entries, ore.smallOres, true);
        return new OreChunk(ore.minVeinY, entries);
    }

    private static void addEntries(List<OreChunk.Entry> entries, Map<IOreMaterial, Integer> ores, boolean small) {
        List<Map.Entry<IOreMaterial, Integer>> sorted = new ArrayList<>(ores.entrySet());
        sorted.sort(
            Comparator.comparingInt(
                (Map.Entry<IOreMaterial, Integer> entry) -> entry.getKey()
                    .getId())
                .thenComparing(
                    entry -> entry.getKey()
                        .getInternalName()));
        for (Map.Entry<IOreMaterial, Integer> entry : sorted) {
            IOreMaterial material = entry.getKey();
            entries.add(new OreChunk.Entry(material, material.getInternalName(), entry.getValue(), small));
        }
    }

    @Override
    public int oilFluidUpperBound(String planet, String fluidKey) {
        PlanetRegistry.PlanetInfo info = PlanetRegistry.byName(planet);
        if (info == null) return -1;
        if (fluidKey == null) return 0;
        for (GTUOFluid fluid : info.fluids) {
            if (fluidKey.equals(fluid.Registry)) {
                return VirtualOilField.upperBoundPerChunkPerCycle(fluid);
            }
        }
        return 0;
    }

    @Override
    public boolean autoResetVein() {
        return Config.spaceCenterAutoResetVein;
    }

    @Override
    public double oilYieldFactor() {
        return Config.spaceCenterOilYieldFactor;
    }

    @Override
    public boolean consumeMiningPipe() {
        if (MINING_PIPE == null) return false;
        return depleteInput(GTUtility.copyAmount(1, MINING_PIPE));
    }

    @Override
    public boolean consumeDrillingFluid() {
        if (gregtech.api.enums.ItemList.sDrillingFluid == null) return false;
        FluidStack fluid = new FluidStack(gregtech.api.enums.ItemList.sDrillingFluid, DRILLING_FLUID_PER_ORE);
        if (!depleteInput(fluid, true)) return false;
        return depleteInput(fluid, false);
    }

    @Override
    public void emitOre(OreChunk.Entry ore) {
        if (ore == null || ore.material == null) return;
        ItemStack oreStack = ore.material.getPart(OrePrefixes.ore, 1);
        if (oreStack == null) return;
        GTRecipe recipe = RecipeMaps.maceratorRecipes.findRecipeQuery()
            .caching(true)
            .items(oreStack)
            .voltage(Long.MAX_VALUE)
            .find();
        if (recipe == null) {
            itemBuffer.add(oreStack.copy());
            return;
        }
        for (int i = 0; i < recipe.mOutputs.length; i++) {
            int chance = recipe.getOutputChance(i);
            if (chance < 10000 && machineRandom.nextInt(10000) >= chance) continue;
            ItemStack out = recipe.mOutputs[i].copy();
            if (!ore.small) out.stackSize *= 1 + machineRandom.nextInt(4);
            if (out.stackSize > 0) itemBuffer.add(out);
        }
    }

    @Override
    public void emitOil(String planet, int amount) {
        if (amount <= 0) return;
        String registry = drillingFluid(planet);
        if (registry == null) return;
        Integer current = fluidBuffer.get(registry);
        fluidBuffer.put(registry, (current == null ? 0 : current) + amount);
    }

    /** 把缓冲推到输出总线/输出仓（批次结束或手动按钮时调用）。 */
    public void flushBuffers() {
        for (ItemStack stack : itemBuffer) {
            addOutputPartial(stack);
        }
        itemBuffer.clear();
        for (Map.Entry<String, Integer> entry : fluidBuffer.entrySet()) {
            net.minecraftforge.fluids.Fluid fluid = FluidRegistry.getFluid(entry.getKey());
            if (fluid != null && entry.getValue() > 0) {
                addOutputPartial(new FluidStack(fluid, entry.getValue()));
            }
        }
        fluidBuffer.clear();
    }

    // ------------------------------------------------------------------
    // 主循环（不可超频，总功耗 = 全部可运行虚拟机相加）
    // ------------------------------------------------------------------

    @Override
    @NotNull
    public CheckRecipeResult checkProcessing() {
        mEfficiencyIncrease = 10000;
        mEfficiency = 10000 - (getIdealStatus() - getRepairStatus()) * 1000;

        reconcileMachines();
        int rocketTier = rocketTier();
        if (rocketTier <= 0) return SimpleCheckRecipeResult.ofFailure("futa_sc_no_rocket");

        List<SpaceCenterMachine> runnable = new ArrayList<>();
        long totalEu = 0;
        for (SpaceCenterMachine machine : machines) {
            if (!isRunnable(machine, rocketTier)) continue;
            runnable.add(machine);
            totalEu += machine.euPerTick();
        }
        updateHoloPlanet(runnable);
        if (runnable.isEmpty()) return SimpleCheckRecipeResult.ofFailure("futa_sc_no_machine");

        if (totalEu > getMaxInputEu()) {
            return CheckRecipeResultRegistry.insufficientPower(totalEu);
        }

        // 润滑油：每台每秒 1000mB（正停着等料的机器不扣润滑油）
        int lubricantMachines = 0;
        for (SpaceCenterMachine machine : runnable) {
            if (machine.pauseReason == null) lubricantMachines++;
        }
        if (lubricantMachines > 0) {
            FluidStack lubricant = Materials.Lubricant
                .getFluid((long) lubricantMachines * Config.spaceCenterLubricantPerMachine);
            if (lubricant == null || !depleteInput(lubricant, true)) {
                return SimpleCheckRecipeResult.ofFailure("futa_sc_no_lubricant");
            }
            depleteInput(lubricant, false);
        }

        for (SpaceCenterMachine machine : runnable) {
            if (machine.pauseReason != null && !SpaceCenterMachine.PAUSE_AREA_EXHAUSTED.equals(machine.pauseReason)) {
                machine.pauseReason = null;
            }
        }

        for (SpaceCenterMachine machine : runnable) {
            machine.advance(BATCH_TICKS, this);
        }
        flushBuffers();

        mMaxProgresstime = BATCH_TICKS;
        mEUt = (int) -totalEu;
        return CheckRecipeResultRegistry.SUCCESSFUL;
    }

    /**
     * 全息投影轮播当前有可运行虚拟机的星球，每 {@value #HOLO_SWITCH_BATCHES} 个批次换一颗。
     * 编码：0 = 不显示，1..126 = DimensionHelper 下标 + 1，127 = 线框兜底。
     */
    private void updateHoloPlanet(List<SpaceCenterMachine> runnable) {
        TreeSet<String> planets = new TreeSet<>();
        for (SpaceCenterMachine machine : runnable) {
            planets.add(machine.planet);
        }
        byte packet = 0;
        if (!planets.isEmpty()) {
            holoBatch++;
            String shown = (String) planets.toArray()[Math.floorMod(holoBatch / HOLO_SWITCH_BATCHES, planets.size())];
            PlanetRegistry.PlanetInfo info = PlanetRegistry.byName(shown);
            int idx = info == null ? -1 : info.dimHelperIndex;
            if (idx >= 0 && idx < HOLO_FALLBACK_SLOT) {
                packet = (byte) (1 + idx);
            } else {
                packet = (byte) (1 + HOLO_FALLBACK_SLOT);
            }
        }
        setHoloPacket(packet);
    }

    private void setHoloPacket(byte packet) {
        if (packet == holoPacket) return;
        holoPacket = packet;
        IGregTechTileEntity base = getBaseMetaTileEntity();
        if (base != null) base.sendBlockEvent(GregTechTileClientEvents.CHANGE_CUSTOM_DATA, packet);
    }

    @Override
    public byte getUpdateData() {
        return holoPacket;
    }

    @Override
    public void onValueUpdate(byte aValue) {
        int packet = aValue & 0x7F;
        clientHoloIndex = packet == 0 ? -1 : packet - 1;
    }

    /** 客户端特效用：DimensionHelper 下标；-1 = 不显示；{@link #HOLO_FALLBACK_SLOT} = 线框兜底。 */
    public int clientHoloIndex() {
        return clientHoloIndex;
    }

    @Override
    public void onFirstTick(IGregTechTileEntity aBaseMetaTileEntity) {
        super.onFirstTick(aBaseMetaTileEntity);
        if (aBaseMetaTileEntity.isServerSide()) reconcileMachines();
    }

    @Override
    public void onPostTick(IGregTechTileEntity aBaseMetaTileEntity, long aTick) {
        super.onPostTick(aBaseMetaTileEntity, aTick);
        if (holoPacket != 0 && !aBaseMetaTileEntity.isActive()) setHoloPacket((byte) 0);
    }

    // ------------------------------------------------------------------
    // 槽位（火箭）与 GUI
    // ------------------------------------------------------------------

    @Override
    protected @NotNull MTEMultiBlockBaseGui<?> getGui() {
        return new SpaceCenterGui(this);
    }

    @Override
    protected boolean canUseControllerSlotForRecipe() {
        return false;
    }

    @Override
    public boolean isItemValidForSlot(int aSlot, ItemStack aStack) {
        return aSlot == 1 && GcCompat.rocketTierOf(aStack) > 0;
    }

    @Override
    public boolean isValidSlot(int aSlot) {
        return aSlot == 1;
    }

    @Override
    public boolean supportsTerminalRightCornerColumn() {
        return false;
    }

    @Override
    public boolean supportsLogo() {
        return false;
    }

    // ------------------------------------------------------------------
    // 贴图（GT 原生铱锇机械方块 + 原版矿机正面覆盖）/ 音效 / 提示
    // ------------------------------------------------------------------

    @Override
    public ITexture[] getTexture(IGregTechTileEntity baseMetaTileEntity, ForgeDirection side, ForgeDirection facing,
        int colorIndex, boolean active, boolean redstoneLevel) {
        ITexture casing = getCasingTextureForId(Casings.MiningOsmiridiumCasing.textureId);
        if (side == facing) {
            if (active) {
                return new ITexture[] { casing, TextureFactory.builder()
                    .addIcon(OVERLAY_FRONT_ORE_DRILL_ACTIVE)
                    .extFacing()
                    .build(),
                    TextureFactory.builder()
                        .addIcon(OVERLAY_FRONT_ORE_DRILL_ACTIVE_GLOW)
                        .extFacing()
                        .glow()
                        .build() };
            }
            return new ITexture[] { casing, TextureFactory.builder()
                .addIcon(OVERLAY_FRONT_ORE_DRILL)
                .extFacing()
                .build(),
                TextureFactory.builder()
                    .addIcon(OVERLAY_FRONT_ORE_DRILL_GLOW)
                    .extFacing()
                    .glow()
                    .build() };
        }
        return new ITexture[] { casing };
    }

    @Override
    protected SoundResource getActivitySoundLoop() {
        return SoundResource.GT_MACHINES_OIL_DRILL_LOOP;
    }

    @Override
    protected MultiblockTooltipBuilder createTooltip() {
        String front = StatCollector.translateToLocal("futa_gtnh.space_center.tt.front");
        String baseEdge = StatCollector.translateToLocal("futa_gtnh.space_center.tt.base_edge");
        String frameName = StatCollector.translateToLocal("futa_gtnh.space_center.tt.frame");
        MultiblockTooltipBuilder tt = new MultiblockTooltipBuilder();
        tt.addMachineType(StatCollector.translateToLocal("futa_gtnh.space_center.machine_type"))
            .addInfo(StatCollector.translateToLocal("futa_gtnh.space_center.desc.0"))
            .addInfo(StatCollector.translateToLocal("futa_gtnh.space_center.desc.1"))
            .addInfo(StatCollector.translateToLocal("futa_gtnh.space_center.desc.2"))
            .addSeparator()
            .beginStructureBlock(
                SpaceCenterStructure.WIDTH,
                SpaceCenterStructure.HEIGHT,
                SpaceCenterStructure.WIDTH,
                false)
            .addController(front)
            .addCasingInfoMin(
                Casings.MiningOsmiridiumCasing.getLocalizedName(),
                SpaceCenterStructure.MINING_CASING_MIN,
                false)
            .addCasingInfoExactly(
                Casings.ComputerCasing.getLocalizedName(),
                SpaceCenterStructure.COMPUTER_CASING_COUNT,
                false)
            .addCasingInfoExactly(
                Casings.AdvancedComputerCasing.getLocalizedName(),
                SpaceCenterStructure.ADV_COMPUTER_COUNT,
                false)
            .addCasingInfoExactly(
                Casings.SuperconductingCoilBlock.getLocalizedName(),
                SpaceCenterStructure.COIL_COUNT,
                false)
            .addCasingInfoExactly(
                Casings.BorosilicateGlassAny.getLocalizedName(),
                SpaceCenterStructure.GLASS_COUNT,
                false)
            .addCasingInfoExactly(frameName, SpaceCenterStructure.FRAME_COUNT, false)
            .addInputBus(baseEdge, 1)
            .addInputHatch(baseEdge, 1)
            .addOutputBus(baseEdge, 1)
            .addOutputHatch(baseEdge, 1)
            .addEnergyHatch(baseEdge, 1)
            .addMaintenanceHatch(baseEdge, 1)
            .toolTipFinisher("GregTech");
        return tt;
    }

    // ------------------------------------------------------------------
    // NBT
    // ------------------------------------------------------------------

    @Override
    public void saveNBTData(NBTTagCompound aNBT) {
        super.saveNBTData(aNBT);
        aNBT.setIntArray("storedMiners", storedMiners);
        aNBT.setIntArray("storedDrillers", storedDrillers);

        NBTTagList sectorList = new NBTTagList();
        for (Map.Entry<String, Integer> entry : planetNextSector.entrySet()) {
            NBTTagCompound tag = new NBTTagCompound();
            tag.setString("planet", entry.getKey());
            tag.setInteger("sector", entry.getValue());
            sectorList.appendTag(tag);
        }
        aNBT.setTag("planetNextSector", sectorList);

        NBTTagList configList = new NBTTagList();
        for (Map.Entry<String, PlanetConfig> entry : planetConfigs.entrySet()) {
            NBTTagCompound tag = new NBTTagCompound();
            tag.setString("planet", entry.getKey());
            PlanetConfig config = entry.getValue();
            tag.setIntArray("miners", config.miners);
            tag.setIntArray("drillers", config.drillers);
            if (config.fluidKey != null) tag.setString("fluid", config.fluidKey);
            configList.appendTag(tag);
        }
        aNBT.setTag("planetConfigs", configList);

        NBTTagList machineList = new NBTTagList();
        for (SpaceCenterMachine machine : machines) {
            NBTTagCompound tag = new NBTTagCompound();
            tag.setInteger(
                "type",
                machine.type()
                    .ordinal());
            SpaceCenterMachine.saveCommon(tag, machine);
            machine.save(tag);
            machineList.appendTag(tag);
        }
        aNBT.setTag("machines", machineList);
    }

    @Override
    public void loadNBTData(NBTTagCompound aNBT) {
        super.loadNBTData(aNBT);
        planetConfigs.clear();
        NBTTagList configList = aNBT.getTagList("planetConfigs", 10);
        for (int i = 0; i < configList.tagCount(); i++) {
            NBTTagCompound tag = configList.getCompoundTagAt(i);
            PlanetConfig config = new PlanetConfig();
            int[] miners = tag.getIntArray("miners");
            int[] drillers = tag.getIntArray("drillers");
            for (int t = 0; t < 4 && t < miners.length; t++) config.miners[t] = Math.max(0, miners[t]);
            for (int t = 0; t < 4 && t < drillers.length; t++) config.drillers[t] = Math.max(0, drillers[t]);
            config.fluidKey = tag.hasKey("fluid") ? tag.getString("fluid") : null;
            planetConfigs.put(tag.getString("planet"), config);
        }

        if (aNBT.hasKey("storedMiners")) {
            int[] sm = aNBT.getIntArray("storedMiners");
            int[] sd = aNBT.getIntArray("storedDrillers");
            for (int t = 0; t < 4; t++) {
                storedMiners[t] = t < sm.length ? Math.max(0, sm[t]) : 0;
                storedDrillers[t] = t < sd.length ? Math.max(0, sd[t]) : 0;
            }
        } else {
            // 兼容 2.1.x 旧存档：把此前已部署的台数折算为内部库存
            for (int t = 0; t < 4; t++) {
                storedMiners[t] = deployedCount(true, t + 1);
                storedDrillers[t] = deployedCount(false, t + 1);
            }
        }

        planetNextSector.clear();
        NBTTagList sectorList = aNBT.getTagList("planetNextSector", 10);
        for (int i = 0; i < sectorList.tagCount(); i++) {
            NBTTagCompound tag = sectorList.getCompoundTagAt(i);
            planetNextSector.put(tag.getString("planet"), Math.max(0, tag.getInteger("sector")));
        }

        machines.clear();
        NBTTagList machineList = aNBT.getTagList("machines", 10);
        for (int i = 0; i < machineList.tagCount(); i++) {
            NBTTagCompound tag = machineList.getCompoundTagAt(i);
            SpaceCenterMachine.Type type = tag.getInteger("type") == 1 ? SpaceCenterMachine.Type.DRILLER
                : SpaceCenterMachine.Type.MINER;
            SpaceCenterMachine machine = SpaceCenterMachine
                .create(type, SpaceCenterMachine.clamp(tag.getInteger("tier"), 1, 4), tag.getString("planet"));
            machine.progress = Math.max(0, tag.getInteger("progress"));
            machine.pauseReason = tag.hasKey("pause") ? tag.getString("pause") : null;
            machine.load(tag);
            machines.add(machine);
            if (machine instanceof SpaceCenterMiner miner) {
                Integer cur = planetNextSector.get(miner.planet);
                if (cur == null || cur <= miner.sector) {
                    planetNextSector.put(miner.planet, miner.sector + 1);
                }
            }
        }
        clampConfigsToStored();
    }

    // ------------------------------------------------------------------
    // GUI 数据访问
    // ------------------------------------------------------------------

    public List<SpaceCenterMachine> machines() {
        return machines;
    }
}
