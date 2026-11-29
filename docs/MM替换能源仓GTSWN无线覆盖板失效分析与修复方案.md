# MM 替换能源仓导致 GTSWN 无线覆盖板失效问题分析与修复方案

## 1. 问题现象

使用 **Matter Manipulator（物质操纵者）** 的**替换模式（Exchange）** 更换多方块机器上的 GT 能源仓（带有 GTSWN 无线能源覆盖板）时：
- 替换完成后聊天栏已正常提示：`GTSWN：MM 批次已处理完毕。无线链路安装：xx；实际消耗激光真空管：xx。`
- 新能源仓表面也已出现无线覆盖板特效；
- **但机器开机后立即跳电，实际未从无线电网正常供上电**；必须手动拆掉覆盖板或能源仓重新安装后才能恢复正常。

---

## 2. 根因分析（基于字节码核对）

涉及模组版本：`matter-manipulator-0.2.0-GTNH.jar`、`gtswn-v2.1.19.jar`。

### 2.1 MM 替换模式抓取并保留了旧仓覆盖板 NBT

在 `MMState.getExchangeBlocks(...)` 中，MM 替换每个匹配方块时的处理顺序为：

```java
PendingBlock pending = replaceWithSpec.instantiate(world, x, y, z);
pending.analyze(world.getTileEntity(x, y, z), -1); // 分析旧方块（旧能源仓）
pending.migrate();
```

1. `pending.analyze(oldTileEntity, -1)` 会调用 `GTAnalysisResult`，把**旧能源仓**各面的覆盖板（`mCovers`）连同其序列化 NBT（`CoverData.coverData`）一并捕获下来。
2. `pending.migrate()` 会调用 `GTAnalysisResult.migrate()`，但该方法仅重置了 `mGTMode`、`mTTParams`、`mAmperes`，**并未清理或重置 `mCovers` 中 GTSWN 无线覆盖板的 `coverData`**。

### 2.2 安装新覆盖板后，新配置立即被旧 NBT 覆盖

当 `PendingBuild` 放上**新能源仓**并执行 `GTAnalysisResult.installCover(...)` 时，执行顺序如下：

1. 调用 `CoverPlacer.placeCover(player, coverStack, newTileEntity, side)` 放置无线覆盖板；
   - 在 GTSWN 的 `GTAnalysisResultMixin.gtswn$installLaserCover(...)` 中，只要检测到 `getCoverAtSide(side) instanceof GTswnCoverWirelessBase` 且物品匹配，就会触发 `CopySummary.linkInstalled(...)`，输出“无线链路安装”提示。
2. **紧接着**，`GTAnalysisResult.installCover(...)` 判断 `cover.allowsCopyPasteTool()`：
   - `GTswnCoverWirelessBase.allowsCopyPasteTool()` 返回 `true`；
   - 因此 MM 紧接着调用 `newTileEntity.updateAttachedCover(coverData.coverID, side, coverData.coverData)`，将**旧能源仓覆盖板的 `coverData` NBT** 覆盖写入新能源仓的覆盖板中。

### 2.3 `GTswn_Cover_EnergyWireless` 读取旧参数后不会自动重算

在 `GTswn_Cover_EnergyWireless.readDataFromNbt(...)` 中，覆盖板会直接从 NBT 恢复：
- `voltage`
- `amperage`（来自 `amperageDecimal` / `amperage`）
- `capacity = CoverMaths.bufferCapacity(voltage, amperage)`
- `configured`
- `storedEU`

而 `GTswn_Cover_EnergyWireless.doCoverThings(...)` 的第一行校验即为：

```java
if (!this.configured || this.voltage <= 0 || this.amperage <= 0.0 || this.capacity <= 0L) {
    return;
}
```

并且后续运行时不会再反向校验宿主 `BaseMetaTileEntity` 的实际额定电压/安培数。因此：
- 若跨电压/跨安培升级替换（如旧仓为低电压或低安培），新仓覆盖板会被旧 `coverData` 锁死在旧的 `voltage` / `amperage` / `capacity` 上，开机瞬间供电不足导致跳电；
- 若旧覆盖板处于未配置（`configured = false` / `voltage <= 0`）状态，新仓覆盖板也会保持停机不拉电状态。
- 手动撬下覆盖板或拆掉重放时，重新走了完整初始化配置流程，因此恢复正常。

---

## 3. `futa_gtnh` 内 Mixin 修复方案

### 3.1 设计原则

- **只修正“替换模式（`migrate()`）”路径，不影响正常复制粘贴**：
  - 只有替换模式会调用 `GTAnalysisResult.migrate()`，普通复制粘贴（`MMState.getAnalysis()`）不会调用。
  - 因此在普通复制粘贴时仍可保留源机器上自定义过的无线覆盖板配置，仅在替换模式下按新能源仓重新校准。
- **遵循 `futa_gtnh` 现有 Mixin 规范**：
  - 使用 `@Pseudo` + `@Mixin(targets = ..., remap = false)`；
  - 在 `FutaGtnhMixinPlugin` 中检测目标模组（Matter Manipulator 与 GTSWN）存在后再启用，保持可选依赖兼容性。

### 3.2 具体实现步骤

1. **新增 Mixin 类**（如 `com.futa_gtnh.mixins.MixinMmGtswnExchangeCover`）：
   - 目标：`com.recursive_pineapple.matter_manipulator.common.building.GTAnalysisResult`。
   - 添加标记字段：
     ```java
     @Unique
     private transient boolean futa$migrated;
     ```
   - **注入 `migrate()`（`@At("TAIL")`）**：
     - 将 `this.futa$migrated = true;`。
   - **注入 `clone()`（`@At("TAIL")`）**：
     - 将 `futa$migrated` 同步复制到返回值对象上，避免 `PendingBlock` / `GTAnalysisResult` 克隆后丢失标记。
   - **注入 `installCover(IBlockApplyContext, IGregTechTileEntity, ForgeDirection, CoverData)`（`@At("TAIL")`）**：
     - 仅当 `this.futa$migrated` 为 `true` 时处理；
     - 获取 `Cover cover = tileEntity.getCoverAtSide(side)`；
     - 若 `cover` 为 `com.miaokatze.gtswn.common.covers.GTswn_Cover_EnergyWireless`：
       1. 从**新能源仓 `tileEntity`** 获取实际额定输入电压与安培数：
          - 激光靶仓（`LaserHatchUtil.isLaserHatch(mte)`）：通过 `LaserHatchUtil.getLaserVoltage(mte)` 与 `LaserHatchUtil.getLaserAmperage(mte)` 获取；
          - 普通/多安能源仓：通过 `BaseMetaTileEntity.getInputVoltage()` 与 `BaseMetaTileEntity.getInputAmperage()` 获取。
       2. 调用 `GTswn_Cover_EnergyWireless.configure(newVoltage, newAmperage)`：该方法会重新计算 `voltage`、`amperage`、`capacity`、置 `configured = true`，并立即执行 `refillFromNetwork(...)`。
       3. 补调 `registerIntoNodeIndex()` 与 `tileEntity.markDirty()`，确保 GTSWN 节点索引与服务端数据同步一致。
     - *(可选扩展)* 若覆盖板为 `GTswn_Cover_DynamoWireless`，也可视需要同步重置其 `configured` / `amperageConfigured` 或按 `getOutputVoltage()` / `getOutputAmperage()` 重新校准。

2. **更新 `FutaGtnhMixinPlugin.java` 与 `mixins.futa_gtnh.json`**：
   - 在 `mixins.futa_gtnh.json` 的 `"mixins"` 列表中注册 `MixinMmGtswnExchangeCover`。
   - 在 `FutaGtnhMixinPlugin.shouldApplyMixin(...)` 中为该 Mixin 增加探测门控：仅当 `com.recursive_pineapple.matter_manipulator.common.building.GTAnalysisResult` 与 `com.miaokatze.gtswn.common.covers.GTswn_Cover_EnergyWireless` 均存在（且所需方法签名校验通过）时返回 `true`，否则返回 `false` 跳过。

### 3.3 预期效果与验证点

- **验证 1（跨等级替换）**：用 MM 替换模式将带 GTSWN 无线覆盖板的低阶能源仓替换为高阶能源仓（或激光靶仓），替换后无需手动拆装，机器可直接以新仓规格稳定开机供电。
- **验证 2（普通复制粘贴回归）**：普通 Copy/Paste 复制带 GTSWN 无线覆盖板的机器时，不走 `migrate()`，原有覆盖板配置与连接行为保持不变。
- **验证 3（缺模组兼容）**：未安装 Matter Manipulator 或 GTSWN 时，`FutaGtnhMixinPlugin` 自动跳过该 Mixin，不影响启动。
