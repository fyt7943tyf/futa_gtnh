package com.futa_gtnh.spacecenter;

import static com.gtnewhorizon.structurelib.structure.StructureUtility.transpose;

import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

import com.gtnewhorizon.structurelib.structure.IStructureDefinition;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.StructureDefinition;

/**
 * 「深空采矿指挥中心」的 7×7×8 轨道指挥塔结构定义（固定高度，全 GTNH 原生方块）。
 *
 * <p>
 * 整体随控制器朝向旋转：控制器在底座前缘正中（{@code '~'} 在 Y=0 层的第 0 行第 3 列），
 * 结构朝控制器背面延伸 6 格、向上延伸 7 格。
 *
 * <p>
 * <b>形状数组的写法是 StructureLib {@code transpose} 的输入</b>：
 * {@code String[层(顶 Y=7 → 底 Y=0)][深度行(前 → 后)][水平列(左 → 右)]}，
 * 因此 {@link #HORIZONTAL_OFFSET}=3、{@link #VERTICAL_OFFSET}=7、{@link #DEPTH_OFFSET}=0。
 */
final class SpaceCenterStructure {

    static final String PIECE_MAIN = "main";

    static final char CONTROLLER = '~';
    static final char CASING = 'C';
    static final char HATCH = 'H';
    static final char COMPUTER = 'P';
    static final char ADV_COMPUTER = 'S';
    static final char COIL = 'K';
    static final char GLASS = 'G';
    static final char FRAME = 'F';
    static final char AIR = '.';

    enum Kind {
        CASING,
        HATCH_OR_CASING,
        COMPUTER,
        ADV_COMPUTER,
        COIL,
        GLASS,
        FRAME,
        AIR
    }

    static final int HORIZONTAL_OFFSET = 3;
    static final int VERTICAL_OFFSET = 7;
    static final int DEPTH_OFFSET = 0;
    static final int WIDTH = 7;
    static final int HEIGHT = 8;

    // spotless:off
    /**
     * 7×7×8 轨道采矿指挥塔（顶 Y=7 → 底 Y=0）：
     * <ul>
     *   <li>Y=7：四角铱锇框架天线尖端；</li>
     *   <li>Y=6：四角天线基座（铱锇采矿机械方块）+ 内侧 4 个高级计算机发射节点；</li>
     *   <li>Y=5：四角 + 内侧 4 根铱锇框架塔柱；</li>
     *   <li>Y=4：上层平台 + 3×3 超导线圈发射环（中心镂空 '.' 为上行通道）；</li>
     *   <li>Y=3/1：硼硅玻璃观察室 + 中央超导线圈核心柱；</li>
     *   <li>Y=2：计算机外壳腰线 + 中央高级计算机核心；</li>
     *   <li>Y=0：铱锇采矿机械方块重型底座 + 计算机/高级计算机基座 + 边缘仓室 + 控制器。</li>
     * </ul>
     */
    static final String[][] MAIN = {
        // Y=7 (Spire Tips)
        {
            "F     F",
            "       ",
            "       ",
            "       ",
            "       ",
            "       ",
            "F     F"
        },
        // Y=6 (Antenna Crown + 4 Emitter Nodes)
        {
            "C     C",
            "       ",
            "  S S  ",
            "       ",
            "  S S  ",
            "       ",
            "C     C"
        },
        // Y=5 (Telemetry Pylons)
        {
            "F     F",
            "       ",
            "  F F  ",
            "       ",
            "  F F  ",
            "       ",
            "F     F"
        },
        // Y=4 (Upper Deck + Superconducting Emitter Ring)
        {
            "F     F",
            " CCCCC ",
            " CKKKC ",
            " CK.KC ",
            " CKKKC ",
            " CCCCC ",
            "F     F"
        },
        // Y=3 (Upper Glass Chamber)
        {
            "F     F",
            " CGGGC ",
            " G   G ",
            " G K G ",
            " G   G ",
            " CGGGC ",
            "F     F"
        },
        // Y=2 (Mid Telemetry Core)
        {
            "F     F",
            " PGGGP ",
            " G   G ",
            " G S G ",
            " G   G ",
            " PGGGP ",
            "F     F"
        },
        // Y=1 (Lower Glass Chamber)
        {
            "F     F",
            " CGGGC ",
            " G   G ",
            " G K G ",
            " G   G ",
            " CGGGC ",
            "F     F"
        },
        // Y=0 (Heavy Base Platform + Controller)
        {
            "HHH~HHH",
            "HCCCCCH",
            "HCPPPCH",
            "HCPSPCH",
            "HCPPPCH",
            "HCCCCCH",
            "HHHHHHH"
        }
    };
    // spotless:on

    static final int MINING_CASING_MIN = count(MAIN, CASING);
    static final int HATCH_SLOTS = count(MAIN, HATCH);
    static final int COMPUTER_CASING_COUNT = count(MAIN, COMPUTER);
    static final int ADV_COMPUTER_COUNT = count(MAIN, ADV_COMPUTER);
    static final int COIL_COUNT = count(MAIN, COIL);
    static final int GLASS_COUNT = count(MAIN, GLASS);
    static final int FRAME_COUNT = count(MAIN, FRAME);

    private SpaceCenterStructure() {}

    static Kind kindOf(char c) {
        switch (c) {
            case CASING:
                return Kind.CASING;
            case HATCH:
                return Kind.HATCH_OR_CASING;
            case COMPUTER:
                return Kind.COMPUTER;
            case ADV_COMPUTER:
                return Kind.ADV_COMPUTER;
            case COIL:
                return Kind.COIL;
            case GLASS:
                return Kind.GLASS;
            case FRAME:
                return Kind.FRAME;
            case AIR:
                return Kind.AIR;
            default:
                return null;
        }
    }

    /**
     * 装配 StructureLib 结构定义，并校验形状内所有非空字符都具备有效元素绑定。
     */
    static <T> IStructureDefinition<T> build(Function<Kind, IStructureElement<T>> elementFor) {
        if (MAIN.length != HEIGHT) {
            throw new IllegalStateException("深空采矿指挥中心结构高度应为 " + HEIGHT + "，实际为 " + MAIN.length);
        }
        StructureDefinition.Builder<T> builder = StructureDefinition.builder();
        Set<Character> chars = new TreeSet<>();
        for (int level = 0; level < MAIN.length; level++) {
            if (MAIN[level].length != WIDTH) {
                throw new IllegalStateException("深空采矿指挥中心第 " + level + " 层深度不是 " + WIDTH);
            }
            for (String row : MAIN[level]) {
                if (row.length() != WIDTH) {
                    throw new IllegalStateException("深空采矿指挥中心有一行不是 " + WIDTH + " 格宽: " + row);
                }
                for (char c : row.toCharArray()) {
                    if (c == CONTROLLER || c == ' ') continue;
                    if (kindOf(c) == null) {
                        throw new IllegalStateException("深空采矿指挥中心结构用到了未登记字符 '" + c + "'");
                    }
                    chars.add(c);
                }
            }
        }
        builder.addShape(PIECE_MAIN, transpose(MAIN));
        for (char c : chars) {
            IStructureElement<T> element = elementFor.apply(kindOf(c));
            if (element == null) {
                throw new IllegalStateException("深空采矿指挥中心结构元素 '" + c + "' 没有实现");
            }
            builder.addElement(c, element);
        }
        return builder.build();
    }

    private static int count(String[][] shape, char c) {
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
}
