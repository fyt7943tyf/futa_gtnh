package com.futa_gtnh.spacecenter;

import java.util.HashMap;
import java.util.Map;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.World;
import net.minecraft.world.WorldSavedData;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.event.world.WorldEvent;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;

/**
 * 星球种子存档：各维度的世界 seed 在维度首次加载时捕获，写进主世界的
 * {@link WorldSavedData}（{@code mapStorage}，随存档走、跨重启有效）。
 *
 * <p>
 * 1.7.10 + Galacticraft 的外星维度（{@code WorldProviderSpace}）默认继承主世界的世界种子；
 * 因此若某星球尚未被实际加载过，{@link #seedOf(int)} 会回落到主世界种子，让虚拟矿机/钻机无需
 * 「先亲自飞过去一趟」就能离线复现该星球的真实矿脉与油田分布；若某维度实际加载过且有独立种子，
 * 则以捕获到的实际种子为准。
 */
public final class PlanetSeeds extends WorldSavedData {

    private static final String DATA_NAME = "futa_gtnh.planet_seeds";

    /** 维度 id -> 世界 seed。 */
    private final Map<Integer, Long> seeds = new HashMap<>();

    /** 内存镜像（快速查询）。 */
    private static volatile Map<Integer, Long> cache = new HashMap<>();

    public PlanetSeeds(String name) {
        super(name);
    }

    /** 只在服务端注册事件；客户端从不需要种子。 */
    public static void register() {
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(new EventHandler());
    }

    public static final class EventHandler {

        @SubscribeEvent
        public void onWorldLoad(WorldEvent.Load event) {
            World world = event.world;
            if (world == null || world.isRemote) return;
            capture(world);
        }
    }

    /** 捕获一个已加载维度的种子（含主世界）。 */
    public static void capture(World world) {
        int dimId = world.provider.dimensionId;
        long seed = world.getSeed();
        if (cache.containsKey(dimId) && cache.get(dimId) == seed) return;
        World storageWorld = world.provider.dimensionId == 0 ? world : DimensionManager.getWorld(0);
        if (storageWorld == null) {
            cache.put(dimId, seed);
            return;
        }
        PlanetSeeds data = (PlanetSeeds) storageWorld.mapStorage.loadData(PlanetSeeds.class, DATA_NAME);
        if (data == null) {
            data = new PlanetSeeds(DATA_NAME);
            storageWorld.mapStorage.setData(DATA_NAME, data);
        }
        data.seeds.put(dimId, seed);
        data.markDirty();
        cache = new HashMap<>(data.seeds);
    }

    /**
     * @return 该维度的世界 seed；未加载过时回落到主世界种子（若主世界也未就绪则返回 null）。
     */
    public static Long seedOf(int dimensionId) {
        Long seed = cache.get(dimensionId);
        if (seed != null) return seed;
        World world = DimensionManager.getWorld(dimensionId);
        if (world != null && !world.isRemote) {
            capture(world);
            return cache.get(dimensionId);
        }
        // Galacticraft 外星维度默认共享主世界种子；仅返回而不写入 cache，以便后续实际加载时仍能捕获覆盖值
        Long overworldSeed = cache.get(0);
        if (overworldSeed != null) return overworldSeed;
        World overworld = DimensionManager.getWorld(0);
        if (overworld != null && !overworld.isRemote) {
            capture(overworld);
            return overworld.getSeed();
        }
        return null;
    }

    @Override
    public void readFromNBT(NBTTagCompound nbt) {
        seeds.clear();
        net.minecraft.nbt.NBTTagList list = nbt.getTagList("seeds", 10);
        for (int i = 0; i < list.tagCount(); i++) {
            NBTTagCompound tag = list.getCompoundTagAt(i);
            seeds.put(tag.getInteger("dim"), tag.getLong("seed"));
        }
        cache = new HashMap<>(seeds);
    }

    @Override
    public void writeToNBT(NBTTagCompound nbt) {
        net.minecraft.nbt.NBTTagList list = new net.minecraft.nbt.NBTTagList();
        for (Map.Entry<Integer, Long> entry : seeds.entrySet()) {
            NBTTagCompound tag = new NBTTagCompound();
            tag.setInteger("dim", entry.getKey());
            tag.setLong("seed", entry.getValue());
            list.appendTag(tag);
        }
        nbt.setTag("seeds", list);
    }
}
