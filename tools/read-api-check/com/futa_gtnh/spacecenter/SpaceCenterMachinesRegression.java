package com.futa_gtnh.spacecenter;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import net.minecraft.nbt.NBTTagCompound;

import com.gtnewhorizon.structurelib.structure.IStructureDefinition;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.StructureUtility;

import com.futa_gtnh.spacecenter.SpaceCenterMachine.OreChunk;

/**
 * 深空采矿指挥中心回归检查：数值口径、7×7×8 结构定义、几何锚点、中英文词条占位符、
 * 矿机一次性下潜 + 外推螺旋扇区、钻机指定油田上界产出、存档恢复与缺料暂停。
 */
public final class SpaceCenterMachinesRegression {

    private static int checks;

    private static final int TICK_LIMIT = 2_000_000;

    private SpaceCenterMachinesRegression() {}

    private static final class FakeHost implements MachineHost {

        final Map<String, OreChunk> ores = new HashMap<>();
        final Map<String, Integer> oilUpperBounds = new HashMap<>();
        String fluid = "fluid.a";
        boolean autoReset = true;
        boolean unknownPlanet;
        double factor = 0.8D;
        int nextSector = 1;
        int pipes = Integer.MAX_VALUE;
        int drillingFluid = Integer.MAX_VALUE;
        int pipesUsed;
        int drillingFluidUsed;
        final List<String> mined = new ArrayList<>();
        final List<String> emittedOil = new ArrayList<>();

        @Override
        public OreChunk simulateChunk(String planet, int era, int chunkX, int chunkZ) {
            if (unknownPlanet) return null;
            return ores.get(era + ":" + chunkX + ":" + chunkZ);
        }

        @Override
        public int oilFluidUpperBound(String planet, String fluidKey) {
            if (unknownPlanet) return -1;
            if (fluidKey == null) return 0;
            Integer bound = oilUpperBounds.get(fluidKey);
            return bound == null ? 0 : bound;
        }

        @Override
        public String drillingFluid(String planet) {
            return fluid;
        }

        @Override
        public int allocateNextSector(String planet) {
            return nextSector++;
        }

        @Override
        public boolean autoResetVein() {
            return autoReset;
        }

        @Override
        public double oilYieldFactor() {
            return factor;
        }

        @Override
        public boolean consumeMiningPipe() {
            if (pipes <= 0) return false;
            pipes--;
            pipesUsed++;
            return true;
        }

        @Override
        public boolean consumeDrillingFluid() {
            if (drillingFluid < 2000) return false;
            drillingFluid -= 2000;
            drillingFluidUsed += 2000;
            return true;
        }

        @Override
        public void emitOre(OreChunk.Entry ore) {
            mined.add(ore.name);
        }

        @Override
        public void emitOil(String planet, int amount) {
            emittedOil.add(fluid + ":" + amount);
        }
    }

    private static OreChunk.Entry ore(String name, int count, boolean small) {
        return new OreChunk.Entry(null, name, count, small);
    }

    private static OreChunk standardOre() {
        return new OreChunk(40, Arrays.asList(ore("A", 3, false), ore("B", 2, false), ore("C", 1, true)));
    }

    private static void fill(FakeHost host, int era, OreChunk ore) {
        for (int cx = -64; cx <= 64; cx++) {
            for (int cz = -64; cz <= 64; cz++) {
                host.ores.put(era + ":" + cx + ":" + cz, ore);
            }
        }
    }

    private static void step(SpaceCenterMachine machine, FakeHost host, int ticks) {
        if (machine.pauseReason != null && !SpaceCenterMachine.PAUSE_AREA_EXHAUSTED.equals(machine.pauseReason)) {
            machine.pauseReason = null;
        }
        machine.advance(ticks, host);
    }

    private static void run(SpaceCenterMachine machine, int ticks, FakeHost host) {
        for (int left = ticks; left > 0; left -= 20) {
            step(machine, host, Math.min(20, left));
        }
    }

    private static void runUntil(SpaceCenterMachine machine, FakeHost host, Predicate<SpaceCenterMachine> done) {
        for (int ticks = 0; ticks < TICK_LIMIT; ticks += 20) {
            if (done.test(machine)) return;
            step(machine, host, 20);
        }
        throw new IllegalStateException("FAILED: state machine never settled (stuck?)");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new IllegalStateException("FAILED: " + message);
        checks++;
    }

    public static void main(String[] args) throws Exception {
        tierNumbersMatchSpec();
        structureDefinitionBuilds();
        effectsGeometryMatchesStructure();
        langPlaceholdersAreConsistent();
        sectorSpiralIsNonOverlapping();
        minerDescendsOnceThenMines();
        minerMissingPipePausesWithoutProgress();
        minerMissingFluidRetriesSameOre();
        minerSaveLoadResumesWithoutRemining();
        minerResetDropsOldSectorQueue();
        minerAdvancesThroughAreaAndExpandsSector();
        minerUnknownPlanetPauses();
        drillerDescendsThenPumpsSelectedFluidOnly();
        System.out.println("Space center machine regression: " + checks + " checks passed");
    }

    // ------------------------------------------------------------------

    private static void tierNumbersMatchSpec() {
        long[] minerEu = { 48, 192, 768, 3072 };
        int[] minerCycle = { 240, 100, 40, 15 };
        int[] minerSide = { 6, 8, 12, 18 };
        long[] drillerEu = { 112, 448, 1792, 7168 };
        int[] drillerDescendCycle = { 30, 15, 7, 3 };
        for (int tier = 1; tier <= 4; tier++) {
            check(SpaceCenterMachine.minerEu(tier) == minerEu[tier - 1], "miner EU/t T" + tier);
            check(SpaceCenterMachine.minerCycle(tier) == minerCycle[tier - 1], "miner cycle T" + tier);
            check(SpaceCenterMachine.minerAreaSide(tier) == minerSide[tier - 1], "miner area T" + tier);
            check(SpaceCenterMachine.drillerEu(tier) == drillerEu[tier - 1], "driller EU/t T" + tier);

            SpaceCenterMiner miner = new SpaceCenterMiner(tier, "moon");
            check(miner.euPerTick() == minerEu[tier - 1] && miner.cycleTicks() == minerCycle[tier - 1],
                "miner instance numbers T" + tier);

            SpaceCenterDriller driller = new SpaceCenterDriller(tier, "moon");
            check(driller.euPerTick() == drillerEu[tier - 1] && driller.cycleTicks() == drillerDescendCycle[tier - 1],
                "driller descending cycle T" + tier);
            driller.descendRemaining = 0;
            check(driller.cycleTicks() == 8, "driller bottom cycle T" + tier);
        }
    }

    private static void structureDefinitionBuilds() {
        check(
            SpaceCenterStructure.kindOf(SpaceCenterStructure.AIR) == SpaceCenterStructure.Kind.AIR,
            "air is a registered structure element");

        Map<IStructureElement<Object>, Character> byElement = new HashMap<>();
        char[] allChars = { SpaceCenterStructure.CASING, SpaceCenterStructure.HATCH, SpaceCenterStructure.COMPUTER,
            SpaceCenterStructure.ADV_COMPUTER, SpaceCenterStructure.COIL, SpaceCenterStructure.GLASS,
            SpaceCenterStructure.FRAME, SpaceCenterStructure.AIR };

        IStructureDefinition<Object> definition = SpaceCenterStructure.build(kind -> {
            IStructureElement<Object> element = StructureUtility.ofChain(StructureUtility.isAir());
            for (char c : allChars) {
                if (SpaceCenterStructure.kindOf(c) == kind) byElement.put(element, c);
            }
            return element;
        });

        Map<Character, Integer> counts = cells(definition, SpaceCenterStructure.PIECE_MAIN, byElement);
        check(
            counts.getOrDefault(SpaceCenterStructure.CASING, 0) == SpaceCenterStructure.MINING_CASING_MIN,
            "casing count matches constant: " + counts.get(SpaceCenterStructure.CASING));
        check(
            counts.getOrDefault(SpaceCenterStructure.HATCH, 0) == SpaceCenterStructure.HATCH_SLOTS,
            "hatch slot count matches constant: " + counts.get(SpaceCenterStructure.HATCH));
        check(
            counts.getOrDefault(SpaceCenterStructure.COMPUTER, 0) == SpaceCenterStructure.COMPUTER_CASING_COUNT,
            "computer casing count matches constant: " + counts.get(SpaceCenterStructure.COMPUTER));
        check(
            counts.getOrDefault(SpaceCenterStructure.ADV_COMPUTER, 0) == SpaceCenterStructure.ADV_COMPUTER_COUNT,
            "advanced computer count matches constant: " + counts.get(SpaceCenterStructure.ADV_COMPUTER));
        check(
            counts.getOrDefault(SpaceCenterStructure.COIL, 0) == SpaceCenterStructure.COIL_COUNT,
            "coil count matches constant: " + counts.get(SpaceCenterStructure.COIL));
        check(
            counts.getOrDefault(SpaceCenterStructure.GLASS, 0) == SpaceCenterStructure.GLASS_COUNT,
            "glass count matches constant: " + counts.get(SpaceCenterStructure.GLASS));
        check(
            counts.getOrDefault(SpaceCenterStructure.FRAME, 0) == SpaceCenterStructure.FRAME_COUNT,
            "frame count matches constant: " + counts.get(SpaceCenterStructure.FRAME));
        check(counts.getOrDefault(SpaceCenterStructure.AIR, 0) == 1, "central emitter aperture air cell");

        check(SpaceCenterStructure.MAIN.length == SpaceCenterStructure.HEIGHT, "tower height is 8");
        check(countChar(SpaceCenterStructure.MAIN, SpaceCenterStructure.CONTROLLER) == 1, "single controller");
        check(
            SpaceCenterStructure.MAIN[SpaceCenterStructure.VERTICAL_OFFSET][SpaceCenterStructure.DEPTH_OFFSET]
                .charAt(SpaceCenterStructure.HORIZONTAL_OFFSET) == SpaceCenterStructure.CONTROLLER,
            "controller sits at (HORIZONTAL_OFFSET, VERTICAL_OFFSET, DEPTH_OFFSET)");
    }

    private static Map<Character, Integer> cells(IStructureDefinition<Object> definition, String piece,
        Map<IStructureElement<Object>, Character> byElement) {
        Map<Character, Integer> counts = new TreeMap<>();
        for (IStructureElement<Object> cell : definition.getStructureFor(piece)) {
            Character c = cell == null ? null : byElement.get(cell);
            if (c != null) counts.merge(c, 1, Integer::sum);
        }
        return counts;
    }

    private static int countChar(String[][] shape, char c) {
        int n = 0;
        for (String[] level : shape) {
            for (String row : level) {
                for (int i = 0; i < row.length(); i++) {
                    if (row.charAt(i) == c) n++;
                }
            }
        }
        return n;
    }

    private static void effectsGeometryMatchesStructure() {
        for (int[] dir : new int[][] { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } }) {
            SpaceCenterGeometry.Anchors anchors = SpaceCenterGeometry.compute(0, 0, 0, dir[0], dir[1]);
            check(anchors != null, "anchors computed for dir " + dir[0] + "," + dir[1]);
            check(anchors.centerX == 3 * dir[0] && anchors.centerZ == 3 * dir[1], "center column offset 3");
            check(anchors.topY == 7, "topY is 7");
            check(anchors.cornerAntennas.size() == 4, "4 corner spires");
            check(anchors.emitters.size() == 4, "4 emitter nodes");
            check(
                SpaceCenterGeometry.isTowerPresent(anchors, towerCheck(dir)),
                "real MAIN shape passes isTowerPresent for dir " + dir[0] + "," + dir[1]);
        }
        check(SpaceCenterGeometry.compute(0, 0, 0, 0, 0) == null, "zero direction rejected");
        check(
            !SpaceCenterGeometry.isTowerPresent(
                SpaceCenterGeometry.compute(0, 0, 0, 1, 0),
                new SpaceCenterGeometry.BlockPresenceCheck() {

                    @Override
                    public boolean isEmitterAt(int x, int y, int z) {
                        return false;
                    }

                    @Override
                    public boolean isCoilAt(int x, int y, int z) {
                        return false;
                    }
                }),
            "unbuilt controller fails isTowerPresent");
    }

    private static SpaceCenterGeometry.BlockPresenceCheck towerCheck(int[] dir) {
        int dx = dir[0], dz = dir[1];
        return new SpaceCenterGeometry.BlockPresenceCheck() {

            private char charAt(int wx, int wy, int wz) {
                int row = wx * dx + wz * dz;
                int col = -wx * dz + wz * dx + SpaceCenterStructure.WIDTH / 2;
                int layer = SpaceCenterStructure.HEIGHT - 1 - wy;
                if (layer < 0 || layer >= SpaceCenterStructure.HEIGHT || row < 0
                    || row >= SpaceCenterStructure.WIDTH
                    || col < 0
                    || col >= SpaceCenterStructure.WIDTH) return ' ';
                return SpaceCenterStructure.MAIN[layer][row].charAt(col);
            }

            @Override
            public boolean isEmitterAt(int x, int y, int z) {
                return charAt(x, y, z) == SpaceCenterStructure.ADV_COMPUTER;
            }

            @Override
            public boolean isCoilAt(int x, int y, int z) {
                return charAt(x, y, z) == SpaceCenterStructure.COIL;
            }
        };
    }

    private static final String LANG_DIR = "src/main/resources/assets/futa_gtnh/lang/";
    private static final String LANG_PREFIX = "futa_gtnh.space_center.";
    private static final Pattern PLACEHOLDER = Pattern.compile("%(?:\\d+\\$)?s");

    private static void langPlaceholdersAreConsistent() throws Exception {
        Map<String, String> zh = loadLang("zh_CN.lang");
        Map<String, String> en = loadLang("en_US.lang");
        check(zh.keySet().equals(en.keySet()), "zh/en key sets are identical");
        check(zh.size() > 60, "lang files were actually loaded: " + zh.size());

        Map<String, Integer> argCounts = new LinkedHashMap<>();
        argCounts.put("gui.hdr0", 3);
        argCounts.put("gui.hdr1", 5);
        argCounts.put("gui.rocket_ok", 1);
        argCounts.put("gui.wh_counts", 3);
        argCounts.put("gui.locked", 1);
        argCounts.put("gui.tt_oils", 1);
        argCounts.put("gui.more_veins", 1);
        argCounts.put("gui.tt_reset", 1);
        argCounts.put("gui.tt.miner", 5);
        argCounts.put("gui.tt.driller", 5);
        argCounts.put("gui.tt_driller_rate", 1);
        argCounts.put("gui.tt_pool_line", 3);
        argCounts.put("gui.tt_add_machine", 1);
        for (Map.Entry<String, Integer> entry : argCounts.entrySet()) {
            String key = LANG_PREFIX + entry.getKey();
            check(placeholders(zh.get(key)) == entry.getValue(), "zh placeholders of " + entry.getKey());
            check(placeholders(en.get(key)) == entry.getValue(), "en placeholders of " + entry.getKey());
        }
        for (String key : zh.keySet()) {
            if (argCounts.containsKey(key.substring(LANG_PREFIX.length()))) continue;
            int zhCount = placeholders(zh.get(key));
            int enCount = placeholders(en.get(key));
            check(zhCount == enCount, "zh/en placeholder parity of " + key);
            check(zhCount == 0, "formatted entry is not registered in the arity table: " + key);
        }
    }

    private static int placeholders(String value) {
        if (value == null) return -1;
        int n = 0;
        Matcher matcher = PLACEHOLDER.matcher(value);
        while (matcher.find()) n++;
        return n;
    }

    private static Map<String, String> loadLang(String name) throws Exception {
        Map<String, String> entries = new LinkedHashMap<>();
        for (String line : Files.readAllLines(new File(LANG_DIR + name).toPath(), StandardCharsets.UTF_8)) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
            int eq = trimmed.indexOf('=');
            if (eq < 0) continue;
            String key = trimmed.substring(0, eq).trim();
            if (key.startsWith(LANG_PREFIX)) entries.put(key, trimmed.substring(eq + 1));
        }
        return entries;
    }

    private static void sectorSpiralIsNonOverlapping() {
        Set<String> seen = new HashSet<>();
        for (int s = 0; s < 25; s++) {
            int[] c = SpaceCenterMiner.sectorCoords(s);
            check(seen.add(c[0] + ":" + c[1]), "sector " + s + " spiral coordinate is unique");
        }
        int[] s0 = SpaceCenterMiner.sectorCoords(0);
        int[] s1 = SpaceCenterMiner.sectorCoords(1);
        check(s0[0] == 0 && s0[1] == 0, "sector 0 is origin");
        check(s1[0] == 1 && s1[1] == 0, "sector 1 steps outward");

        // T4 18×18 矿机在相邻扇区 0 和 1 的区块完全不重叠
        SpaceCenterMiner m0 = new SpaceCenterMiner(4, "moon", 0);
        SpaceCenterMiner m1 = new SpaceCenterMiner(4, "moon", 1);
        m0.chunkIndex = 18 * 18 - 1;
        m1.chunkIndex = 0;
        int maxX0 = m0.currentChunk()[0];
        int minX1 = m1.currentChunk()[0];
        check(maxX0 < minX1, "T4 adjacent sectors do not overlap: " + maxX0 + " < " + minX1);
    }

    /** 一次性下潜 64 根管道，之后切换区块不再重复消耗管道。 */
    private static void minerDescendsOnceThenMines() {
        FakeHost host = new FakeHost();
        fill(host, 0, standardOre());
        SpaceCenterMiner miner = new SpaceCenterMiner(1, "moon");
        int cycle = miner.cycleTicks();
        int descend = SpaceCenterMiner.DEFAULT_DESCEND_DEPTH;

        check(miner.descendRemaining == descend, "new miner starts with 64 pipes to descend");
        run(miner, descend * cycle - 1, host);
        check(host.pipesUsed == descend - 1, "descending consumes one pipe per cycle: " + host.pipesUsed);
        check(host.mined.isEmpty(), "no ore while descending");

        run(miner, cycle, host);
        check(host.pipesUsed == descend, "last pipe of the descent");
        check(host.mined.isEmpty(), "still no ore on the cycle that finishes the descent");

        run(miner, cycle * 6, host);
        check(host.pipesUsed == descend, "pipes stop being consumed once at the bottom");
        check(host.mined.equals(Arrays.asList("A", "A", "A", "B", "B", "C")), "6 ores in entry order: " + host.mined);
        check(host.drillingFluidUsed == 6 * 2000, "2000mB per ore: " + host.drillingFluidUsed);
        check(miner.remainingBlocks() == 0, "chunk queue drained");

        // 切到下一区块后直接继续挖，绝不再烧管道
        run(miner, cycle * 7, host);
        check(miner.chunkIndex == 1, "advances to chunk 1: " + miner.chunkIndex);
        check(host.pipesUsed == descend, "no extra pipes consumed on chunk 1: " + host.pipesUsed);
        check(host.mined.size() == 12, "mines second chunk immediately: " + host.mined.size());
    }

    private static void minerMissingPipePausesWithoutProgress() {
        FakeHost host = new FakeHost();
        fill(host, 0, standardOre());
        host.pipes = 5;
        SpaceCenterMiner miner = new SpaceCenterMiner(1, "moon");
        runUntil(miner, host, m -> m.pauseReason != null);
        check(host.pipesUsed == 5, "stops at the last available pipe: " + host.pipesUsed);
        check(SpaceCenterMachine.PAUSE_NO_MINING_PIPE.equals(miner.pauseReason), "paused for mining pipe");
        check(miner.chunkIndex == 0 && host.mined.isEmpty(), "no progress without pipes");

        host.pipes = 1000;
        runUntil(miner, host, m -> host.mined.size() == 6);
        check(host.pipesUsed == SpaceCenterMiner.DEFAULT_DESCEND_DEPTH,
            "resumes descent where it stopped: " + host.pipesUsed);
        check(host.mined.size() == 6, "then mines the whole chunk");
    }

    private static void minerMissingFluidRetriesSameOre() {
        FakeHost host = new FakeHost();
        fill(host, 0, standardOre());
        host.drillingFluid = 2000 * 3;
        SpaceCenterMiner miner = new SpaceCenterMiner(1, "moon");
        runUntil(miner, host, m -> m.pauseReason != null);
        check(host.mined.equals(Arrays.asList("A", "A", "A")), "mines only what the fluid allows: " + host.mined);
        check(SpaceCenterMachine.PAUSE_NO_DRILLING_FLUID.equals(miner.pauseReason), "paused for drilling fluid");

        host.drillingFluid = 2000 * 10;
        runUntil(miner, host, m -> host.mined.size() == 6);
        check(host.mined.equals(Arrays.asList("A", "A", "A", "B", "B", "C")), "continues with the same ore");
    }

    private static void minerSaveLoadResumesWithoutRemining() {
        FakeHost first = new FakeHost();
        fill(first, 0, standardOre());
        SpaceCenterMiner miner = new SpaceCenterMiner(1, "moon", 3);
        run(miner, 64 * 240 + 2 * 240 + 100, first);
        check(first.mined.equals(Arrays.asList("A", "A")), "two ores before saving: " + first.mined);
        NBTTagCompound saved = new NBTTagCompound();
        miner.save(saved);

        FakeHost second = new FakeHost();
        fill(second, 0, standardOre());
        SpaceCenterMachine restored = SpaceCenterMachine.create(SpaceCenterMachine.Type.MINER, 1, "moon");
        restored.load(saved);
        check(((SpaceCenterMiner) restored).sector == 3, "sector restored from NBT");
        runUntil(restored, second, m -> second.mined.size() == 4);
        check(second.pipesUsed == 0, "no extra descent after reload: " + second.pipesUsed);
        check(second.mined.equals(Arrays.asList("A", "B", "B", "C")), "exactly remaining ores: " + second.mined);

        // 下潜到一半存档：读档后只补完剩下的管道
        FakeHost third = new FakeHost();
        fill(third, 0, standardOre());
        SpaceCenterMiner mid = new SpaceCenterMiner(1, "moon");
        run(mid, 10 * 240, third);
        check(mid.descendRemaining == 54, "half-way down: " + mid.descendRemaining);
        NBTTagCompound midSaved = new NBTTagCompound();
        mid.save(midSaved);
        FakeHost fourth = new FakeHost();
        fill(fourth, 0, standardOre());
        SpaceCenterMachine midRestored = SpaceCenterMachine.create(SpaceCenterMachine.Type.MINER, 1, "moon");
        midRestored.load(midSaved);
        runUntil(midRestored, fourth, m -> fourth.mined.size() == 6);
        check(fourth.pipesUsed == 54, "only remaining pipes: " + fourth.pipesUsed);
        check(fourth.mined.equals(Arrays.asList("A", "A", "A", "B", "B", "C")), "whole chunk once");

        // 越界 / 负数 NBT 钳制
        NBTTagCompound corrupt = new NBTTagCompound();
        corrupt.setInteger("sector", -7);
        corrupt.setInteger("chunkIndex", 99999);
        corrupt.setInteger("descend", -50);
        corrupt.setInteger("queued", 12345);
        SpaceCenterMachine salvage = SpaceCenterMachine.create(SpaceCenterMachine.Type.MINER, 1, "moon");
        salvage.load(corrupt);
        SpaceCenterMiner salvaged = (SpaceCenterMiner) salvage;
        check(salvaged.sector == 0 && salvaged.chunkIndex == 35 && salvaged.descendRemaining == 0,
            "out-of-range NBT is clamped");
    }

    private static void minerResetDropsOldSectorQueue() {
        FakeHost host = new FakeHost();
        fill(host, 0, standardOre());
        SpaceCenterMiner miner = new SpaceCenterMiner(1, "moon", 0);
        run(miner, 64 * 240 + 2 * 240 + 100, host);
        check(host.mined.equals(Arrays.asList("A", "A")), "two ores before reset");

        // 在扇区 1 放置不同矿物，验证重置后立刻切换且不重复消耗管道
        int[] s1 = SpaceCenterMiner.sectorCoords(1);
        OreChunk newOre = new OreChunk(24, Collections.singletonList(ore("X", 5, false)));
        host.ores.put("0:" + (s1[0] * 18 - 2) + ":" + (s1[1] * 18 - 2), newOre);
        miner.resetSector(1);
        check(miner.sector == 1 && miner.chunkIndex == 0 && miner.remainingBlocks() == 0, "reset sector state");
        runUntil(miner, host, m -> host.mined.size() == 7);
        check(host.mined.subList(2, 7).stream().allMatch("X"::equals), "no leftover ore from old sector");
        check(host.pipesUsed == 64, "manual sector reset does not re-burn mining pipes: " + host.pipesUsed);
    }

    private static void minerAdvancesThroughAreaAndExpandsSector() {
        OreChunk empty = new OreChunk(Integer.MAX_VALUE, Collections.<OreChunk.Entry>emptyList());
        FakeHost host = new FakeHost();
        fill(host, 0, empty);
        host.autoReset = false;
        SpaceCenterMiner miner = new SpaceCenterMiner(1, "moon");
        runUntil(miner, host, m -> m.pauseReason != null);
        check(miner.chunkIndex == 35, "walked the whole 6x6 area: " + miner.chunkIndex);
        check(SpaceCenterMachine.PAUSE_AREA_EXHAUSTED.equals(miner.pauseReason), "hard stop without auto reset");
        check(host.pipesUsed == 64, "only 64 pipes total across 36 empty chunks: " + host.pipesUsed);

        host.autoReset = true;
        SpaceCenterMiner auto = new SpaceCenterMiner(1, "moon", 0);
        runUntil(auto, host, m -> ((SpaceCenterMiner) m).sector == 1);
        check(auto.chunkIndex == 0 && auto.pauseReason == null, "auto advances to sector 1 and keeps running");
        check(host.pipesUsed == 64 + 64, "auto sector advance does not re-burn pipes");
    }

    private static void minerUnknownPlanetPauses() {
        FakeHost host = new FakeHost();
        SpaceCenterMiner miner = new SpaceCenterMiner(1, "moon");
        miner.descendRemaining = 0;
        runUntil(miner, host, m -> m.pauseReason != null);
        check(SpaceCenterMachine.PAUSE_UNKNOWN_PLANET.equals(miner.pauseReason), "unknown planet pauses");

        fill(host, 0, standardOre());
        runUntil(miner, host, m -> host.mined.size() == 6);
        check(host.mined.size() == 6, "recovers once the planet is known");
    }

    private static void drillerDescendsThenPumpsSelectedFluidOnly() {
        FakeHost host = new FakeHost();
        host.oilUpperBounds.put("fluid.a", 100);
        host.oilUpperBounds.put("fluid.b", 500);
        SpaceCenterDriller driller = new SpaceCenterDriller(1, "moon");

        runUntil(driller, host, m -> ((SpaceCenterDriller) m).descendRemaining == 1);
        check(host.pipesUsed == 63 && host.emittedOil.isEmpty(), "descending: pipes only");
        runUntil(driller, host, m -> ((SpaceCenterDriller) m).atBottom());
        check(host.pipesUsed == 64, "64 pipes to reach the bottom");
        check(driller.cycleTicks() == 8, "8t cycle at the bottom");

        int before = host.emittedOil.size();
        run(driller, 8 * 10, host);
        check(host.pipesUsed == 64, "no pipes while pumping");
        check(host.emittedOil.size() == before + 10, "one emission per 8t cycle: " + host.emittedOil.size());
        check("fluid.a:80".equals(host.emittedOil.get(host.emittedOil.size() - 1)), "selected fluid x0.8");

        // T2 = 2×2=4 区块；选 fluid.b (上界 500/区块) → 500 * 4 * 0.8 = 1600
        host.fluid = "fluid.b";
        SpaceCenterDriller other = new SpaceCenterDriller(2, "moon");
        other.descendRemaining = 0;
        run(other, 8 * 3, host);
        check("fluid.b:1600".equals(host.emittedOil.get(host.emittedOil.size() - 1)), "b across 2x2 area x0.8");

        // 切换油田后 resetRate() 立即生效
        host.fluid = "fluid.a";
        other.resetRate();
        run(other, 8 * 1, host);
        check("fluid.a:320".equals(host.emittedOil.get(host.emittedOil.size() - 1)), "switched oil field recomputed");

        host.factor = 0.5D;
        SpaceCenterDriller half = new SpaceCenterDriller(2, "moon");
        half.descendRemaining = 0;
        run(half, 8 * 1, host);
        check("fluid.a:200".equals(host.emittedOil.get(host.emittedOil.size() - 1)), "yield factor applied");

        FakeHost dry = new FakeHost();
        SpaceCenterDriller dryDriller = new SpaceCenterDriller(1, "moon");
        dryDriller.descendRemaining = 0;
        run(dryDriller, 100, dry);
        check(SpaceCenterMachine.PAUSE_NO_OIL_FIELD.equals(dryDriller.pauseReason), "no field pauses");
        check(dry.emittedOil.isEmpty(), "nothing emitted without a field");

        dry.fluid = "fluid.a";
        dry.unknownPlanet = true;
        SpaceCenterDriller unknown = new SpaceCenterDriller(1, "moon");
        unknown.descendRemaining = 0;
        run(unknown, 100, dry);
        check(SpaceCenterMachine.PAUSE_UNKNOWN_PLANET.equals(unknown.pauseReason), "unknown planet pauses");
    }
}
