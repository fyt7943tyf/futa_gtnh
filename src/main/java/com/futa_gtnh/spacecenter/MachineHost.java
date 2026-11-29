package com.futa_gtnh.spacecenter;

/**
 * 虚拟机向宿主（指挥中心）要资源、交产物、查星球数据的全部出口。
 *
 * <p>
 * 把这些收成一个接口，是为了让 {@link SpaceCenterMiner} / {@link SpaceCenterDriller} 两个状态机
 * 不直接碰 GT 的世界生成与输入仓：它们只依赖本接口、NBT，材料对它们只是个原样传递的句柄，
 * 因而可以在不起游戏、不初始化 GT 的纯 JVM 里跑回归检查（{@code gradlew verifySpaceCenterMachines}）。
 */
public interface MachineHost {

    /**
     * 该星球某区块在给定 era 下的模拟矿石（正常向外扩展采矿时传 {@code era = 0}）。
     *
     * @return 矿石数据；星球未知时 null
     */
    SpaceCenterMachine.OreChunk simulateChunk(String planet, int era, int chunkX, int chunkZ);

    /**
     * 该星球上所选 {@code fluidKey} 油田的单区块单周期（8t）上界产量（mB/周期，按默认无超频速度 0.5 计算）。
     *
     * @return 单区块上界产量；该星球没有此流体返回 0，星球未知返回 -1
     */
    int oilFluidUpperBound(String planet, String fluidKey);

    /**
     * 钻机在该星球要抽的流体注册名（GUI 选中的那一个；没选则是权重最大的那个）。
     *
     * @return 流体注册名；星球没有油田或已不在星球表里时 null
     */
    String drillingFluid(String planet);

    /**
     * 为某颗星球分配下一个尚未被占用的 18×18 区块扇区编号。
     */
    int allocateNextSector(String planet);

    /** 区域采完后是否自动推进到下一扇区继续开采。 */
    boolean autoResetVein();

    /** 钻机固定产量的配置系数。 */
    double oilYieldFactor();

    /** 从输入总线扣 1 根采矿管道。 */
    boolean consumeMiningPipe();

    /** 从输入仓扣一个矿方块份的钻井液。 */
    boolean consumeDrillingFluid();

    /** 交付一个矿石方块的产物（条目原样来自 {@link #simulateChunk} 的结果）。 */
    void emitOre(SpaceCenterMachine.OreChunk.Entry ore);

    /** 交付钻机抽出的流体（mB）。 */
    void emitOil(String planet, int amount);
}
