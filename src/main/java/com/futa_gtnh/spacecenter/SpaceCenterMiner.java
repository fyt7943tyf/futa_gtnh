package com.futa_gtnh.spacecenter;

import java.util.ArrayDeque;

import net.minecraft.nbt.NBTTagCompound;

/**
 * 虚拟采矿场：模拟一台对应等级的 GT 采矿场（Ore Drilling Plant）在目标星球开采。
 *
 * <p>
 * 行为（对齐 GT 原版矿机逻辑，并修复了旧版每区块重复下潜的缺陷）：
 * <ol>
 * <li><b>一次性初始下潜</b>：新部署的矿机下潜 {@link #DEFAULT_DESCEND_DEPTH}（64）格，
 * 每周期消耗 1 根采矿管道；到达底部后不再重复下潜、不再消耗管道；</li>
 * <li><b>向外螺旋分扇区开采</b>：每台矿机独占一个不重叠的 18×18 扇区（{@link #sector}），
 * 从坐标 {@code (0,0)} 开始按螺旋序向外拓展，使用真实 GT 区块坐标（{@code era = 0}）离线模拟；</li>
 * <li><b>开采阶段</b>：每周期耗 2000mB 钻井液、挖掉当前区块队列里的 1 个矿石方块，
 * 产物经打粉机配方产出粉碎矿 ×(1~4)；</li>
 * <li>整个 {@code (2R)×(2R)} 区域采完 → 若 {@code autoResetVein=true} 则向宿主申请下一个
 * 尚未被占用的外围扇区继续开采（不再重复下潜），否则停在「区域采完」等手动重置。</li>
 * </ol>
 */
public class SpaceCenterMiner extends SpaceCenterMachine {

    /** 扇区步长（区块）：对齐 4 级采矿场最大边长 18×18，保证不同扇区互不重叠。 */
    public static final int SECTOR_STRIDE = 18;
    /** 初始部署下潜深度（管道消耗量）。 */
    public static final int DEFAULT_DESCEND_DEPTH = 64;

    /** 当前正在开采的 18×18 扇区编号（0 = 原点扇区，1,2,3... 向外螺旋递增）。 */
    public int sector;
    /** 开采区域内当前区块的线性下标（行优先）。 */
    public int chunkIndex;
    /** 剩余下潜方块数（= 剩余管道消耗；0 = 已到底，之后切区块不再下潜）。 */
    public int descendRemaining = DEFAULT_DESCEND_DEPTH;
    /** 当前区块待挖队列（进区块时按确定性模拟构建）。 */
    private final ArrayDeque<OreChunk.Entry> queue = new ArrayDeque<>();
    /** 当前区块的队列是否已建好：新建 / 读档 / 换扇区后为 false，首次推进时重建。 */
    private boolean queueBuilt;
    /** 读档恢复：重启前当前区块还剩多少方块没挖；-1 = 不需要恢复。 */
    private int resumeRemaining = -1;

    public SpaceCenterMiner(int tier, String planet) {
        this(tier, planet, 0);
    }

    public SpaceCenterMiner(int tier, String planet, int sector) {
        super(tier, planet);
        this.sector = Math.max(0, sector);
    }

    @Override
    public Type type() {
        return Type.MINER;
    }

    @Override
    public long euPerTick() {
        return minerEu(tier);
    }

    @Override
    public int cycleTicks() {
        return minerCycle(tier);
    }

    /** 开采区域边长（区块）。 */
    public int areaSide() {
        return minerAreaSide(tier);
    }

    /**
     * 整数螺旋映射：0 → (0,0)，1 → (1,0)，2 → (1,1)，3 → (0,1)，4 → (-1,1) …
     */
    public static int[] sectorCoords(int sector) {
        if (sector <= 0) return new int[] { 0, 0 };
        int x = 0;
        int z = 0;
        int dx = 1;
        int dz = 0;
        int segmentLength = 1;
        int segmentPassed = 0;
        for (int i = 0; i < sector; i++) {
            x += dx;
            z += dz;
            segmentPassed++;
            if (segmentPassed == segmentLength) {
                segmentPassed = 0;
                int tmp = dx;
                dx = -dz;
                dz = tmp;
                if (dz == 0) segmentLength++;
            }
        }
        return new int[] { x, z };
    }

    /** 当前区块坐标（在当前扇区内行优先遍历，0 号扇区中心落在原点附近）。 */
    public int[] currentChunk() {
        int[] s = sectorCoords(sector);
        int side = areaSide();
        int radius = MINER_RADIUS_CHUNKS[tier - 1];
        int idx = Math.min(Math.max(0, chunkIndex), side * side - 1);
        return new int[] { s[0] * SECTOR_STRIDE + (idx % side - radius + 1),
            s[1] * SECTOR_STRIDE + (idx / side - radius + 1) };
    }

    @Override
    public void advance(int ticks, MachineHost host) {
        if (descendRemaining <= 0 && !queueBuilt) {
            if (!buildChunk(host)) {
                pauseReason = PAUSE_UNKNOWN_PLANET;
                return;
            }
        }
        for (int i = 0; i < ticks; i++) {
            if (pauseReason != null) return;
            progress++;
            if (progress < cycleTicks()) continue;
            progress = 0;
            doCycle(host);
        }
    }

    private void doCycle(MachineHost host) {
        if (descendRemaining > 0) {
            if (!host.consumeMiningPipe()) {
                pauseReason = PAUSE_NO_MINING_PIPE;
                return;
            }
            descendRemaining--;
            if (descendRemaining == 0 && !queueBuilt) {
                if (!buildChunk(host)) pauseReason = PAUSE_UNKNOWN_PLANET;
            }
            return;
        }
        if (!queueBuilt && !buildChunk(host)) {
            pauseReason = PAUSE_UNKNOWN_PLANET;
            return;
        }
        OreChunk.Entry ore = queue.poll();
        if (ore == null) {
            nextChunk(host);
            return;
        }
        if (!host.consumeDrillingFluid()) {
            pauseReason = PAUSE_NO_DRILLING_FLUID;
            queue.addFirst(ore);
            return;
        }
        host.emitOre(ore);
    }

    /**
     * 按确定性模拟（重新）构建当前区块的队列（使用 {@code era = 0} 的真实世界坐标）。
     */
    private boolean buildChunk(MachineHost host) {
        int[] chunk = currentChunk();
        OreChunk ore = host.simulateChunk(planet, 0, chunk[0], chunk[1]);
        if (ore == null) return false;
        queue.clear();
        for (OreChunk.Entry entry : ore.entries) {
            for (int i = 0; i < entry.count; i++) queue.add(entry);
        }
        if (resumeRemaining >= 0) {
            int mined = Math.max(0, queue.size() - resumeRemaining);
            for (int i = 0; i < mined; i++) queue.poll();
            resumeRemaining = -1;
        }
        queueBuilt = true;
        return true;
    }

    private void nextChunk(MachineHost host) {
        int total = areaSide() * areaSide();
        if (chunkIndex + 1 >= total) {
            if (host.autoResetVein()) {
                int allocated = host.allocateNextSector(planet);
                sector = allocated >= 0 ? allocated : sector + 1;
                chunkIndex = 0;
            } else {
                pauseReason = PAUSE_AREA_EXHAUSTED;
                return;
            }
        } else {
            chunkIndex++;
        }
        progress = 0;
        resumeRemaining = -1;
        queueBuilt = false;
        if (!buildChunk(host)) pauseReason = PAUSE_UNKNOWN_PLANET;
    }

    /**
     * 手动重置／推进到指定扇区（不重新下潜、不额外消耗采矿管道）。
     */
    public void resetSector(int newSector) {
        sector = Math.max(0, newSector);
        chunkIndex = 0;
        progress = 0;
        queue.clear();
        queueBuilt = false;
        resumeRemaining = -1;
        pauseReason = null;
    }

    /** 当前区块剩余待挖方块数。 */
    public int remainingBlocks() {
        return queue.size();
    }

    @Override
    public void save(NBTTagCompound nbt) {
        nbt.setInteger("sector", sector);
        nbt.setInteger("chunkIndex", chunkIndex);
        nbt.setInteger("descend", descendRemaining);
        nbt.setInteger("queued", queueBuilt ? queue.size() : -1);
    }

    @Override
    public void load(NBTTagCompound nbt) {
        if (nbt.hasKey("sector")) {
            sector = Math.max(0, nbt.getInteger("sector"));
        } else {
            sector = Math.max(0, nbt.getInteger("era"));
        }
        chunkIndex = clamp(nbt.getInteger("chunkIndex"), 0, areaSide() * areaSide() - 1);
        descendRemaining = Math.max(0, nbt.getInteger("descend"));
        resumeRemaining = Math.max(-1, nbt.getInteger("queued"));
        queueBuilt = false;
    }
}
