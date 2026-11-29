package com.futa_gtnh.spacecenter;

import java.util.ArrayList;
import java.util.List;

/**
 * 深空采矿指挥中心（7×7×8 固定塔体）的几何锚点计算器（两端纯逻辑，客户端特效与回归检查共用）。
 *
 * <p>
 * 控制器位于底座前缘正中 {@code (x, y, z)}，给定背向单位向量 {@code (backX, backZ)}
 * （客户端直接由 {@code gte.getFrontFacing().getOpposite()} 得到），即可确定塔体中心列
 * {@code (centerX, centerZ) = (x + 3·backX, z + 3·backZ)} 以及 4 根角塔天线、4 个发射节点与中心核心柱。
 */
public final class SpaceCenterGeometry {

    /** 塔体存在性探针回调：检查指定世界坐标是否匹配目标关键方块（emitter / coil）。 */
    public interface BlockPresenceCheck {

        boolean isEmitterAt(int x, int y, int z);

        boolean isCoilAt(int x, int y, int z);
    }

    /** 7×7×8 指挥中心塔的几何锚点（世界坐标）。 */
    public static final class Anchors {

        public final int backX, backZ;
        public final int centerX, centerZ;
        public final int baseY;
        public final int topY;
        /** 4 根角部信号塔顶端（Y = baseY + 7）。 */
        public final List<int[]> cornerAntennas = new ArrayList<>(4);
        /** 4 个内圈全息发射节点（Y = baseY + 6）。 */
        public final List<int[]> emitters = new ArrayList<>(4);
        /** 中央核心柱及发射环参考位（Y = baseY + 1..4）。 */
        public final List<int[]> coreBlocks = new ArrayList<>(4);

        Anchors(int backX, int backZ, int centerX, int centerZ, int baseY) {
            this.backX = backX;
            this.backZ = backZ;
            this.centerX = centerX;
            this.centerZ = centerZ;
            this.baseY = baseY;
            this.topY = baseY + SpaceCenterStructure.HEIGHT - 1;
        }
    }

    private static final int CENTER_OFFSET = SpaceCenterStructure.WIDTH / 2;

    private SpaceCenterGeometry() {}

    /**
     * 根据控制器坐标与朝向背向单位向量计算塔体锚点；若 {@code (backX, backZ)} 不是正交水平单位向量返回 null。
     */
    public static Anchors compute(int x, int y, int z, int backX, int backZ) {
        if (Math.abs(backX) + Math.abs(backZ) != 1) return null;
        int centerX = x + CENTER_OFFSET * backX;
        int centerZ = z + CENTER_OFFSET * backZ;
        Anchors anchors = new Anchors(backX, backZ, centerX, centerZ, y);

        // 4 根角塔尖端（相对于中心 (±3, +7, ±3)）
        for (int dx : new int[] { -3, 3 }) {
            for (int dz : new int[] { -3, 3 }) {
                anchors.cornerAntennas.add(new int[] { centerX + dx, y + 7, centerZ + dz });
            }
        }
        // 4 个高级计算机发射节点（相对于中心 (±1, +6, ±1)）
        for (int dx : new int[] { -1, 1 }) {
            for (int dz : new int[] { -1, 1 }) {
                anchors.emitters.add(new int[] { centerX + dx, y + 6, centerZ + dz });
            }
        }
        // 中心柱 Y+1..4
        for (int dy = 1; dy <= 4; dy++) {
            anchors.coreBlocks.add(new int[] { centerX, y + dy, centerZ });
        }
        return anchors;
    }

    /**
     * 快速校验该锚点位置上塔体关键核心部件是否已搭建（避免未搭结构的单块控制器在空中放特效）。
     */
    public static boolean isTowerPresent(Anchors anchors, BlockPresenceCheck check) {
        if (anchors == null || check == null) return false;
        for (int[] emitter : anchors.emitters) {
            if (!check.isEmitterAt(emitter[0], emitter[1], emitter[2])) return false;
        }
        // Y+4 超导线圈环东/西/南/北四个紧邻中心的位置都应是超导线圈
        int cy4 = anchors.baseY + 4;
        return check.isCoilAt(anchors.centerX + 1, cy4, anchors.centerZ)
            && check.isCoilAt(anchors.centerX - 1, cy4, anchors.centerZ)
            && check.isCoilAt(anchors.centerX, cy4, anchors.centerZ + 1)
            && check.isCoilAt(anchors.centerX, cy4, anchors.centerZ - 1);
    }
}
