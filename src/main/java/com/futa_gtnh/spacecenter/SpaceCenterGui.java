package com.futa_gtnh.spacecenter;

import static com.gtnewhorizon.gtnhlib.util.numberformatting.NumberFormatUtil.formatNumber;

import java.util.ArrayList;
import java.util.IllegalFormatException;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.StatCollector;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;

import com.cleanroommc.modularui.api.IPanelHandler;
import com.cleanroommc.modularui.api.drawable.IKey;
import com.cleanroommc.modularui.api.widget.IWidget;
import com.cleanroommc.modularui.api.widget.Interactable;
import com.cleanroommc.modularui.drawable.DynamicDrawable;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.screen.RichTooltip;
import com.cleanroommc.modularui.utils.Alignment;
import com.cleanroommc.modularui.utils.Color;
import com.cleanroommc.modularui.value.ObjectValue;
import com.cleanroommc.modularui.value.sync.IntSyncValue;
import com.cleanroommc.modularui.value.sync.PanelSyncManager;
import com.cleanroommc.modularui.value.sync.StringSyncValue;
import com.cleanroommc.modularui.widget.ParentWidget;
import com.cleanroommc.modularui.widget.Widget;
import com.cleanroommc.modularui.widgets.ButtonWidget;
import com.cleanroommc.modularui.widgets.FluidDisplayWidget;
import com.cleanroommc.modularui.widgets.ItemDisplayWidget;
import com.cleanroommc.modularui.widgets.ListWidget;
import com.cleanroommc.modularui.widgets.SlotGroupWidget;
import com.cleanroommc.modularui.widgets.TextWidget;
import com.cleanroommc.modularui.widgets.layout.Flow;
import com.cleanroommc.modularui.widgets.slot.ItemSlot;
import com.cleanroommc.modularui.widgets.slot.ModularSlot;

import gregtech.api.enums.ItemList;
import gregtech.api.interfaces.IOreMaterial;
import gregtech.api.modularui2.GTGuiTextures;
import gregtech.api.modularui2.GTWidgetThemes;
import gregtech.api.modularui2.common.CommonButtons;
import gregtech.api.objects.GTUOFluid;
import gregtech.common.gui.modularui.multiblock.base.MTEMultiBlockBaseGui;
import gtneioreplugin.plugin.item.ItemDimensionDisplay;
import gtneioreplugin.util.DimensionHelper;

/**
 * 深空采矿指挥中心的 GTNH 原生风格 MUI2 界面（352×250）。
 *
 * <p>
 * 布局分区（从上到下，全流式布局不混用绝对坐标）：
 * <ol>
 * <li><b>顶部遥测终端</b>（344×24，黑底）：火箭等级、不可超频总功耗、润滑油消耗、在役/空闲机台数与运行状态；</li>
 * <li><b>中部分栏工作区</b>（344×114）：
 * <ul>
 * <li>左栏（126×114）：可滚动星球列表，使用 GT NEI Ore Plugin 原生 {@link ItemDimensionDisplay} 3D 星球图标与本地化名称；</li>
 * <li>右栏（214×114）：选中星球的矿脉/重置按钮、1-4 级采矿场与流体钻机计数器（含物品图标与部署/空闲数）、目标油田选择器；</li>
 * </ul>
 * </li>
 * <li><b>机器调度与监控栏</b>（344×18）：导入机器、导出空闲、机器仓库子面板、运行监控子面板；</li>
 * <li><b>底部背包与控制区</b>（344×76）：玩家背包 + 火箭通行证槽 + 电源/结构刷新/消音/维护状态。</li>
 * </ol>
 */
public class SpaceCenterGui extends MTEMultiBlockBaseGui<MTESpaceMiningCenter> {

    private static final char F = '\u001F';
    private static final char R = '\u001E';

    private static final int MAX_PLANET_SLOTS = 64;
    private static final int MAX_MONITOR_ROWS = 48;
    private static final int DARK_TEXT = 0x404040;
    private static final String[] ROMAN = { "I", "II", "III", "IV" };

    /** GUI 选中态：服务端星球表下标（服务端实例内）。 */
    private int selectedPlanet = -1;

    private StringSyncValue planetsValue;
    private StringSyncValue configValue;
    private StringSyncValue statusValue;
    private StringSyncValue poolValue;
    private StringSyncValue machinesValue;
    private IntSyncValue selectedValue;
    private IntSyncValue fluidValue;
    private IntSyncValue actionValue;
    private final IntSyncValue[] counterValues = new IntSyncValue[8];

    private ListWidget<IWidget, ?> planetListWidget;
    private ListWidget<IWidget, ?> monitorListWidget;

    public SpaceCenterGui(MTESpaceMiningCenter mte) {
        super(mte);
    }

    // ------------------------------------------------------------------
    // 面板尺寸与基类开关
    // ------------------------------------------------------------------

    @Override
    protected int getBasePanelWidth() {
        return 352;
    }

    @Override
    protected int getBasePanelHeight() {
        return 250;
    }

    @Override
    protected boolean shouldDisplayVoidExcess() {
        return false;
    }

    @Override
    protected boolean shouldDisplayInputSeparation() {
        return false;
    }

    @Override
    protected boolean shouldDisplayBatchMode() {
        return false;
    }

    @Override
    protected boolean shouldDisplayRecipeLock() {
        return false;
    }

    // ------------------------------------------------------------------
    // Sync 值注册（必须在 build 控件前全部注册完毕）
    // ------------------------------------------------------------------

    @Override
    protected void registerSyncValues(PanelSyncManager syncManager) {
        super.registerSyncValues(syncManager);

        planetsValue = new StringSyncValue(this::encodePlanets);
        syncManager.syncValue("scPlanets", planetsValue);

        configValue = new StringSyncValue(this::encodeConfig);
        syncManager.syncValue("scConfig", configValue);

        statusValue = new StringSyncValue(this::encodeStatus);
        syncManager.syncValue("scStatus", statusValue);

        poolValue = new StringSyncValue(this::encodePool);
        syncManager.syncValue("scPool", poolValue);

        machinesValue = new StringSyncValue(this::encodeMachines);
        syncManager.syncValue("scMachines", machinesValue);

        selectedValue = new IntSyncValue(
            () -> selectedPlanet,
            idx -> { if (idx >= 0 && idx < planets().size()) selectedPlanet = idx; }).allowC2S();
        syncManager.syncValue("scSelected", selectedValue);

        for (int i = 0; i < 8; i++) {
            final int row = i;
            counterValues[i] = new IntSyncValue(() -> configCountRaw(row), val -> applyCount(row, val)).allowC2S();
            syncManager.syncValue("scCnt" + i, counterValues[i]);
        }

        fluidValue = new IntSyncValue(this::fluidSelRaw, this::applyFluidSel).allowC2S();
        syncManager.syncValue("scFluid", fluidValue);

        actionValue = new IntSyncValue(() -> 0, this::doAction).allowC2S();
        syncManager.syncValue("scAction", actionValue);

        planetsValue.setChangeListener(() -> { if (planetListWidget != null) planetListWidget.scheduleResize(); });
        machinesValue.setChangeListener(() -> { if (monitorListWidget != null) monitorListWidget.scheduleResize(); });
    }

    @Override
    protected void initPanelMap(ModularPanel parent, PanelSyncManager syncManager) {
        panelMap.put(
            "warehouse",
            syncManager.syncedPanel("scWarehousePanel", true, (pSync, handler) -> buildWarehousePanel(parent)));
        panelMap.put(
            "monitor",
            syncManager.syncedPanel("scMonitorPanel", true, (pSync, handler) -> buildMonitorPanel(parent)));
    }

    // ------------------------------------------------------------------
    // 主界面布局（4 区垂直列）
    // ------------------------------------------------------------------

    @Override
    public Flow createMainColumn(ModularPanel panel, PanelSyncManager syncManager) {
        return Flow.column()
            .padding(4)
            .childPadding(2)
            .child(buildHeaderTerminal())
            .child(buildWorkspaceRow())
            .child(buildActionBar())
            .child(buildBottomRow(syncManager));
    }

    private IWidget buildHeaderTerminal() {
        return Flow.column()
            .size(344, 24)
            .padding(4, 3)
            .crossAxisAlignment(Alignment.CrossAxis.START)
            .widgetTheme(GTWidgetThemes.BACKGROUND_TERMINAL)
            .child(
                IKey.dynamic(() -> formatHeaderLine(0))
                    .asWidget()
                    .scale(0.85f)
                    .color(Color.WHITE.main)
                    .fullWidth()
                    .height(9))
            .child(
                IKey.dynamic(() -> formatHeaderLine(1))
                    .asWidget()
                    .scale(0.85f)
                    .color(Color.WHITE.main)
                    .fullWidth()
                    .height(9));
    }

    private Flow buildWorkspaceRow() {
        return Flow.row()
            .size(344, 114)
            .childPadding(4)
            .child(buildPlanetListPanel())
            .child(buildConfigPanel());
    }

    // ------------------------------------------------------------------
    // 左栏：可滚动星球列表（GT NEI Ore Plugin 星球方块图标）
    // ------------------------------------------------------------------

    private IWidget buildPlanetListPanel() {
        planetListWidget = new ListWidget<>().full()
            .collapseDisabledChild();

        for (int i = 0; i < MAX_PLANET_SLOTS; i++) {
            final int idx = i;
            Flow row = Flow.row()
                .size(112, 18)
                .childPadding(2)
                .marginBottom(1)
                .setEnabledIf(w -> planetField(idx, 0) != null);

            row.child(
                new ItemDisplayWidget().size(16)
                    .disableThemeBackground(true)
                    .disableHoverThemeBackground(true)
                    .displayAmount(false)
                    .item(new ObjectValue.Dynamic<>(ItemStack.class, () -> planetStackAt(idx), v -> {})));

            row.child(
                new ButtonWidget<>().size(94, 18)
                    .background(
                        new DynamicDrawable(
                            () -> selectedValue.getIntValue() == idx ? GTGuiTextures.BUTTON_STANDARD_PRESSED
                                : GTGuiTextures.BUTTON_STANDARD))
                    .overlay(
                        IKey.dynamic(() -> formatPlanetRowLabel(idx))
                            .alignment(Alignment.CenterLeft)
                            .scale(0.82f))
                    .tooltipAutoUpdate(true)
                    .tooltipBuilder(t -> buildPlanetRowTooltip(t, idx))
                    .onMousePressed(b -> {
                        if (planetField(idx, 0) == null) return true;
                        selectedValue.setIntValue(idx);
                        return true;
                    }));

            planetListWidget.child(row);
        }

        return new ParentWidget<>().size(126, 114)
            .padding(3)
            .background(GTGuiTextures.BACKGROUND_POPUP_STANDARD)
            .child(planetListWidget);
    }

    // ------------------------------------------------------------------
    // 右栏：选中星球机器部署 + 矿脉分布 + 油田选择
    // ------------------------------------------------------------------

    private IWidget buildConfigPanel() {
        ParentWidget<?> container = new ParentWidget<>().size(214, 114)
            .background(GTGuiTextures.BACKGROUND_POPUP_STANDARD);

        TextWidget<?> emptyPrompt = IKey.dynamic(() -> tr("futa_gtnh.space_center.gui.none_selected"))
            .asWidget()
            .color(DARK_TEXT)
            .scale(0.9f)
            .center()
            .setEnabledIf(
                w -> configValue.getStringValue()
                    .isEmpty());

        Flow content = Flow.column()
            .full()
            .padding(3)
            .childPadding(2)
            .setEnabledIf(
                w -> !configValue.getStringValue()
                    .isEmpty());

        // 1) 标题行：图标 + 星球名(T级) + [矿脉] + [重置]
        Flow header = Flow.row()
            .size(208, 18)
            .childPadding(3);
        header.child(
            new ItemDisplayWidget().size(16)
                .disableThemeBackground(true)
                .disableHoverThemeBackground(true)
                .displayAmount(false)
                .item(new ObjectValue.Dynamic<>(ItemStack.class, this::selectedPlanetStack, v -> {})));
        header.child(
            IKey.dynamic(this::formatSelectedTitle)
                .asWidget()
                .color(DARK_TEXT)
                .scale(0.9f)
                .textAlign(Alignment.CenterLeft)
                .expanded()
                .height(16));
        header.child(
            new ButtonWidget<>().size(34, 16)
                .overlay(
                    IKey.dynamic(() -> tr("futa_gtnh.space_center.gui.btn_veins"))
                        .scale(0.8f))
                .tooltipAutoUpdate(true)
                .tooltipBuilder(t -> buildVeinTooltip(t, configValue.getStringValue())));
        header.child(
            new ButtonWidget<>().size(34, 16)
                .overlay(
                    IKey.dynamic(() -> tr("futa_gtnh.space_center.gui.btn_reset"))
                        .scale(0.8f))
                .tooltipAutoUpdate(true)
                .tooltipBuilder(t -> buildResetTooltip(t))
                .onMousePressed(b -> {
                    actionValue.setIntValue(2);
                    return true;
                }));
        content.child(header);

        // 2) 中央机器配置网格：左列采矿场 1-4，右列流体钻机 1-4
        Flow grid = Flow.row()
            .size(208, 68)
            .childPadding(4)
            .child(buildMachineColumn(true))
            .child(buildMachineColumn(false));
        content.child(grid);

        // 3) 底部目标油田选择器
        Flow fluidRow = Flow.row()
            .size(208, 18)
            .childPadding(2);
        fluidRow.child(
            IKey.dynamic(() -> tr("futa_gtnh.space_center.gui.field"))
                .asWidget()
                .color(DARK_TEXT)
                .scale(0.82f)
                .size(24, 14)
                .textAlign(Alignment.CenterLeft));
        fluidRow.child(
            new ButtonWidget<>().size(14, 14)
                .overlay(
                    IKey.str("<")
                        .scale(0.85f))
                .onMousePressed(b -> {
                    fluidValue.setIntValue(Math.max(0, fluidSelRaw() - 1));
                    return true;
                }));
        fluidRow.child(
            new FluidDisplayWidget().size(14)
                .disableThemeBackground(true)
                .disableHoverThemeBackground(true)
                .displayAmount(false)
                .value(new ObjectValue.Dynamic<>(FluidStack.class, this::selectedFluidStack, v -> {}))
                .tooltipAutoUpdate(true)
                .tooltipBuilder(this::buildOilFieldTooltip));
        fluidRow.child(
            IKey.dynamic(this::formatSelectedFluidLabel)
                .asWidget()
                .color(DARK_TEXT)
                .scale(0.82f)
                .textAlign(Alignment.CenterLeft)
                .expanded()
                .height(14)
                .tooltipAutoUpdate(true)
                .tooltipBuilder(this::buildOilFieldTooltip));
        fluidRow.child(
            new ButtonWidget<>().size(14, 14)
                .overlay(
                    IKey.str(">")
                        .scale(0.85f))
                .onMousePressed(b -> {
                    fluidValue.setIntValue(fluidSelRaw() + 1);
                    return true;
                }));
        content.child(fluidRow);

        container.child(emptyPrompt)
            .child(content);
        return container;
    }

    private Flow buildMachineColumn(boolean isMiner) {
        Flow col = Flow.column()
            .size(102, 68)
            .childPadding(1)
            .crossAxisAlignment(Alignment.CrossAxis.START);

        col.child(
            IKey.dynamic(
                () -> tr(isMiner ? "futa_gtnh.space_center.gui.col_miners" : "futa_gtnh.space_center.gui.col_drillers"))
                .asWidget()
                .color(DARK_TEXT)
                .scale(0.78f)
                .size(102, 9));

        for (int t = 0; t < 4; t++) {
            final int tier = t + 1;
            final int rowIdx = (isMiner ? 0 : 4) + t;
            final ItemList template = isMiner ? MTESpaceMiningCenter.MINER_ITEMS[t]
                : MTESpaceMiningCenter.DRILLER_ITEMS[t];

            Flow row = Flow.row()
                .size(102, 14)
                .childPadding(2);

            row.child(
                new ItemDisplayWidget().size(12)
                    .disableThemeBackground(true)
                    .disableHoverThemeBackground(true)
                    .displayAmount(false)
                    .item(template.get(1)));

            row.child(
                IKey.dynamic(() -> formatMachineRowCount(isMiner, tier, rowIdx))
                    .asWidget()
                    .color(DARK_TEXT)
                    .scale(0.8f)
                    .textAlign(Alignment.CenterLeft)
                    .expanded()
                    .height(12)
                    .tooltipAutoUpdate(true)
                    .tooltipBuilder(tip -> buildTierTooltip(tip, isMiner, tier, rowIdx)));

            row.child(
                new ButtonWidget<>().size(12, 12)
                    .overlay(
                        IKey.str("-")
                            .scale(0.8f))
                    .tooltipBuilder(tip -> tip.addLine(tr("futa_gtnh.space_center.gui.tt_shift_step")))
                    .onMousePressed(b -> {
                        int step = Interactable.hasShiftDown() ? 4 : 1;
                        int cur = parseInt(configCount(configValue.getStringValue(), rowIdx));
                        counterValues[rowIdx].setIntValue(Math.max(0, cur - step));
                        return true;
                    }));

            row.child(
                new ButtonWidget<>().size(12, 12)
                    .overlay(
                        IKey.str("+")
                            .scale(0.8f))
                    .tooltipAutoUpdate(true)
                    .tooltipBuilder(tip -> {
                        int avail = poolAvailable(isMiner, tier);
                        if (avail <= 0) {
                            tip.addLine(EnumChatFormatting.RED + tr("futa_gtnh.space_center.gui.tt_no_stock"));
                        } else {
                            tip.addLine(tr("futa_gtnh.space_center.gui.tt_add_machine", avail));
                        }
                        tip.addLine(EnumChatFormatting.GRAY + tr("futa_gtnh.space_center.gui.tt_shift_step"));
                    })
                    .onMousePressed(b -> {
                        int step = Interactable.hasShiftDown() ? 4 : 1;
                        int cur = parseInt(configCount(configValue.getStringValue(), rowIdx));
                        counterValues[rowIdx].setIntValue(cur + step);
                        return true;
                    }));

            col.child(row);
        }
        return col;
    }

    // ------------------------------------------------------------------
    // 中下：机器 I/O 与子面板栏
    // ------------------------------------------------------------------

    private Flow buildActionBar() {
        return Flow.row()
            .size(344, 18)
            .childPadding(4)
            .child(
                new ButtonWidget<>().size(96, 18)
                    .overlay(
                        GTGuiTextures.OVERLAY_BUTTON_IMPORT.asIcon()
                            .size(14, 14)
                            .alignment(Alignment.CenterLeft)
                            .marginLeft(2),
                        IKey.dynamic(() -> tr("futa_gtnh.space_center.gui.btn_import"))
                            .scale(0.82f)
                            .color(DARK_TEXT)
                            .alignment(Alignment.CenterLeft)
                            .asIcon()
                            .expandWidth()
                            .expandHeight()
                            .marginLeft(18))
                    .tooltipBuilder(t -> t.addLine(tr("futa_gtnh.space_center.gui.tt_import")))
                    .onMousePressed(b -> {
                        actionValue.setIntValue(3);
                        return true;
                    }))
            .child(
                new ButtonWidget<>().size(96, 18)
                    .overlay(
                        GTGuiTextures.OVERLAY_BUTTON_EXPORT.asIcon()
                            .size(14, 14)
                            .alignment(Alignment.CenterLeft)
                            .marginLeft(2),
                        IKey.dynamic(() -> tr("futa_gtnh.space_center.gui.btn_export_idle"))
                            .scale(0.82f)
                            .color(DARK_TEXT)
                            .alignment(Alignment.CenterLeft)
                            .asIcon()
                            .expandWidth()
                            .expandHeight()
                            .marginLeft(18))
                    .tooltipBuilder(t -> t.addLine(tr("futa_gtnh.space_center.gui.tt_export_idle")))
                    .onMousePressed(b -> {
                        actionValue.setIntValue(4);
                        return true;
                    }))
            .child(
                new ButtonWidget<>().size(74, 18)
                    .overlay(
                        IKey.dynamic(() -> tr("futa_gtnh.space_center.gui.btn_warehouse"))
                            .scale(0.82f))
                    .tooltipBuilder(t -> t.addLine(tr("futa_gtnh.space_center.gui.tt_warehouse")))
                    .onMousePressed(b -> {
                        toggleSubPanel("warehouse");
                        return true;
                    }))
            .child(
                new ButtonWidget<>().size(66, 18)
                    .overlay(
                        IKey.dynamic(() -> tr("futa_gtnh.space_center.gui.btn_monitor"))
                            .scale(0.82f))
                    .tooltipBuilder(t -> t.addLine(tr("futa_gtnh.space_center.gui.tt_monitor")))
                    .onMousePressed(b -> {
                        toggleSubPanel("monitor");
                        return true;
                    }));
    }

    private void toggleSubPanel(String key) {
        IPanelHandler handler = panelMap.get(key);
        if (handler == null) return;
        if (handler.isPanelOpen()) handler.closePanel();
        else handler.openPanel();
    }

    // ------------------------------------------------------------------
    // 底部：背包 + 火箭通行证槽 + GT 标准控制钮 + 故障提示
    // ------------------------------------------------------------------

    private Flow buildBottomRow(PanelSyncManager syncManager) {
        Flow rightCol = Flow.column()
            .size(174, 76)
            .childPadding(4)
            .crossAxisAlignment(Alignment.CrossAxis.START);

        // Row A: 火箭通行证槽
        Flow rocketRow = Flow.row()
            .size(174, 20)
            .childPadding(4)
            .child(
                new ItemSlot().size(18)
                    .background(GTGuiTextures.SLOT_ITEM_STANDARD)
                    .slot(new ModularSlot(multiblock.inventoryHandler, 1) {

                        @Override
                        public int getSlotStackLimit() {
                            return multiblock.getInventoryStackLimit();
                        }
                    }.singletonSlotGroup())
                    .tooltipBuilder(t -> t.addLine(tr("futa_gtnh.space_center.gui.tt_rocket_slot"))))
            .child(
                Flow.column()
                    .expanded()
                    .height(18)
                    .crossAxisAlignment(Alignment.CrossAxis.START)
                    .child(
                        IKey.dynamic(() -> tr("futa_gtnh.space_center.gui.rocket_slot"))
                            .asWidget()
                            .color(DARK_TEXT)
                            .scale(0.82f)
                            .height(9))
                    .child(
                        IKey.dynamic(this::formatRocketSlotSub)
                            .asWidget()
                            .color(DARK_TEXT)
                            .scale(0.75f)
                            .height(8)));
        rightCol.child(rocketRow);

        // Row B: GT 标准控制钮（电源开关 + 结构刷新 + 消音 + GT Logo）
        Flow ctrlRow = Flow.row()
            .size(174, 20)
            .childPadding(4)
            .child(createPowerSwitchButton().size(18, 18))
            .child(createStructureUpdateButton(syncManager))
            .child(
                CommonButtons.createMuffleButton("mufflerSyncer")
                    .size(18, 18))
            .child(
                new Widget<>().size(18, 18)
                    .widgetTheme(GTWidgetThemes.PICTURE_LOGO));
        rightCol.child(ctrlRow);

        // Row C: 结构 / 维护 / 配方停机摘要
        rightCol.child(
            IKey.dynamic(this::formatFooterDiagnostic)
                .asWidget()
                .color(DARK_TEXT)
                .scale(0.78f)
                .size(174, 24)
                .textAlign(Alignment.TopLeft));

        return Flow.row()
            .size(344, 76)
            .childPadding(8)
            .child(SlotGroupWidget.playerInventory(false))
            .child(rightCol);
    }

    // ------------------------------------------------------------------
    // 子面板：机器仓库 & 运行监控
    // ------------------------------------------------------------------

    private ModularPanel buildWarehousePanel(ModularPanel parent) {
        ModularPanel panel = new ModularPanel("scWarehousePanel").relative(parent)
            .size(252, 198)
            .background(GTGuiTextures.BACKGROUND_STANDARD);
        panel.child(ButtonWidget.panelCloseButton());

        Flow col = Flow.column()
            .full()
            .padding(8)
            .childPadding(3)
            .crossAxisAlignment(Alignment.CrossAxis.START);

        col.child(
            IKey.dynamic(() -> tr("futa_gtnh.space_center.gui.warehouse_title"))
                .asWidget()
                .color(DARK_TEXT)
                .scale(1.0f)
                .height(12));

        for (int i = 0; i < 8; i++) {
            final int rowIdx = i;
            final boolean isMiner = i < 4;
            final int tier = (i % 4) + 1;
            ItemList template = isMiner ? MTESpaceMiningCenter.MINER_ITEMS[tier - 1]
                : MTESpaceMiningCenter.DRILLER_ITEMS[tier - 1];

            Flow row = Flow.row()
                .size(236, 17)
                .childPadding(3);
            row.child(
                new ItemDisplayWidget().size(16)
                    .disableThemeBackground(true)
                    .disableHoverThemeBackground(true)
                    .displayAmount(false)
                    .item(template.get(1)));
            row.child(
                IKey.dynamic(() -> formatWarehouseRow(isMiner, tier))
                    .asWidget()
                    .color(DARK_TEXT)
                    .scale(0.82f)
                    .expanded()
                    .height(14)
                    .textAlign(Alignment.CenterLeft));
            row.child(
                new ButtonWidget<>().size(34, 15)
                    .overlay(
                        IKey.dynamic(() -> tr("futa_gtnh.space_center.gui.btn_exp1"))
                            .scale(0.78f))
                    .onMousePressed(b -> {
                        actionValue.setIntValue(100 + rowIdx);
                        return true;
                    }));
            row.child(
                new ButtonWidget<>().size(34, 15)
                    .overlay(
                        IKey.dynamic(() -> tr("futa_gtnh.space_center.gui.btn_exp_all"))
                            .scale(0.78f))
                    .onMousePressed(b -> {
                        actionValue.setIntValue(200 + rowIdx);
                        return true;
                    }));
            col.child(row);
        }

        col.child(
            IKey.dynamic(() -> tr("futa_gtnh.space_center.gui.warehouse_hint"))
                .asWidget()
                .color(DARK_TEXT)
                .scale(0.75f)
                .size(236, 16)
                .textAlign(Alignment.TopLeft));

        panel.child(col);
        return panel;
    }

    private ModularPanel buildMonitorPanel(ModularPanel parent) {
        ModularPanel panel = new ModularPanel("scMonitorPanel").relative(parent)
            .size(290, 206)
            .background(GTGuiTextures.BACKGROUND_STANDARD);
        panel.child(ButtonWidget.panelCloseButton());

        Flow col = Flow.column()
            .full()
            .padding(8)
            .childPadding(4)
            .crossAxisAlignment(Alignment.CrossAxis.START);

        Flow topRow = Flow.row()
            .size(274, 16)
            .childPadding(6)
            .child(
                IKey.dynamic(() -> tr("futa_gtnh.space_center.gui.monitor_title"))
                    .asWidget()
                    .color(DARK_TEXT)
                    .scale(1.0f)
                    .expanded()
                    .height(14)
                    .textAlign(Alignment.CenterLeft))
            .child(
                new ButtonWidget<>().size(74, 16)
                    .overlay(
                        IKey.dynamic(() -> tr("futa_gtnh.space_center.gui.flush"))
                            .scale(0.8f))
                    .onMousePressed(b -> {
                        actionValue.setIntValue(1);
                        return true;
                    }));
        col.child(topRow);

        monitorListWidget = new ListWidget<>().full()
            .collapseDisabledChild();
        for (int i = 0; i < MAX_MONITOR_ROWS; i++) {
            final int line = i;
            monitorListWidget.child(
                IKey.dynamic(() -> formatMonitorLine(line))
                    .asWidget()
                    .color(Color.WHITE.main)
                    .scale(0.78f)
                    .fullWidth()
                    .height(10)
                    .setEnabledIf(w -> hasMonitorLine(line)));
        }

        col.child(
            new ParentWidget<>().size(274, 164)
                .padding(4)
                .widgetTheme(GTWidgetThemes.BACKGROUND_TERMINAL)
                .child(monitorListWidget));

        panel.child(col);
        return panel;
    }

    // ------------------------------------------------------------------
    // 服务端动作与数据编码
    // ------------------------------------------------------------------

    private void doAction(int value) {
        if (value == 1) {
            multiblock.flushBuffers();
        } else if (value == 2) {
            PlanetRegistry.PlanetInfo info = selected();
            if (info == null) return;
            for (SpaceCenterMachine machine : multiblock.machines()) {
                if (!machine.planet.equals(info.dimName)) continue;
                if (machine instanceof SpaceCenterMiner miner) {
                    miner.resetSector(multiblock.allocateNextSector(info.dimName));
                }
                machine.pauseReason = null;
            }
        } else if (value == 3) {
            multiblock.importMachinesFromInputBus();
        } else if (value == 4) {
            multiblock.exportIdleMachines();
        } else if (value >= 100 && value < 108) {
            int row = value - 100;
            multiblock.exportIdleMachine(row < 4, (row % 4) + 1, false);
        } else if (value >= 200 && value < 208) {
            int row = value - 200;
            multiblock.exportIdleMachine(row < 4, (row % 4) + 1, true);
        }
    }

    private List<PlanetRegistry.PlanetInfo> planets() {
        return PlanetRegistry.planets();
    }

    private PlanetRegistry.PlanetInfo selected() {
        List<PlanetRegistry.PlanetInfo> list = planets();
        if (selectedPlanet < 0 || selectedPlanet >= list.size()) return null;
        return list.get(selectedPlanet);
    }

    /** dimName F abbr F tier F flags F fluids(reg:maxAmount;...) */
    private String encodePlanets() {
        StringBuilder sb = new StringBuilder();
        int rocketTier = multiblock.rocketTier();
        for (PlanetRegistry.PlanetInfo info : planets()) {
            if (sb.length() > 0) sb.append(R);
            int flags = 0;
            if (info.hasVeins()) flags |= 2;
            if (info.hasFluids()) flags |= 4;
            MTESpaceMiningCenter.PlanetConfig config = multiblock.configFor(info.dimName, false);
            if (config != null && config.total() > 0) flags |= 8;
            if (rocketTier > 0 && rocketTier >= info.tierRequirement) flags |= 16;
            if (hasRunningMachine(info.dimName)) flags |= 32;

            StringBuilder fluids = new StringBuilder();
            for (GTUOFluid fluid : info.fluids) {
                if (fluids.length() > 0) fluids.append(';');
                fluids.append(fluid.Registry)
                    .append(':')
                    .append(VirtualOilField.upperBoundPerChunkPerCycle(fluid));
            }
            sb.append(info.dimName)
                .append(F)
                .append(info.abbr)
                .append(F)
                .append(info.tierRequirement)
                .append(F)
                .append(flags)
                .append(F)
                .append(fluids);
        }
        return sb.toString();
    }

    private boolean hasRunningMachine(String dimName) {
        for (SpaceCenterMachine machine : multiblock.machines()) {
            if (machine.planet.equals(dimName) && machine.pauseReason == null) return true;
        }
        return false;
    }

    /** planetName F abbr F tierReq F m0..m3 F d0..d3 F fluidIdx F veins */
    private String encodeConfig() {
        PlanetRegistry.PlanetInfo info = selected();
        if (info == null) return "";
        MTESpaceMiningCenter.PlanetConfig config = multiblock.configFor(info.dimName, false);
        StringBuilder sb = new StringBuilder(info.dimName).append(F)
            .append(info.abbr)
            .append(F)
            .append(info.tierRequirement)
            .append(F);
        for (int i = 0; i < 4; i++) sb.append(config == null ? 0 : config.miners[i])
            .append(i < 3 ? ',' : ' ');
        sb.append(F);
        for (int i = 0; i < 4; i++) sb.append(config == null ? 0 : config.drillers[i])
            .append(i < 3 ? ',' : ' ');
        sb.append(F)
            .append(fluidIndexOf(info, config == null ? null : config.fluidKey))
            .append(F)
            .append(encodeVeins(info));
        return sb.toString();
    }

    private static String encodeVeins(PlanetRegistry.PlanetInfo info) {
        TreeMap<Integer, List<String>> byWeight = new TreeMap<>((a, b) -> Integer.compare(b, a));
        for (gregtech.common.WorldgenGTOreLayer vein : info.veins) {
            if (vein.mPrimary == null) continue;
            byWeight.computeIfAbsent((int) vein.mWeight, w -> new ArrayList<>())
                .add(vein.mPrimary.getInternalName());
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<Integer, List<String>> entry : byWeight.entrySet()) {
            List<String> names = entry.getValue();
            names.sort(String::compareTo);
            for (String name : names) {
                if (sb.length() > 0) sb.append(',');
                sb.append(name)
                    .append(':')
                    .append(entry.getKey());
            }
        }
        return sb.toString();
    }

    private int fluidIndexOf(PlanetRegistry.PlanetInfo info, String fluidKey) {
        if (fluidKey == null) return 0;
        for (int i = 0; i < info.fluids.size(); i++) {
            if (info.fluids.get(i).Registry.equals(fluidKey)) return i;
        }
        return 0;
    }

    /**
     * [0]rocketTier [1]eu [2]running [3]deployedMiners [4]deployedDrillers
     * [5]availMiners [6]availDrillers [7]lubricantPerSec [8]structureOk [9]failureId [10]active
     */
    private String encodeStatus() {
        long eu = 0;
        int running = 0;
        int lubricated = 0;
        int depMiners = 0;
        int depDrillers = 0;
        int rocketTier = multiblock.rocketTier();
        for (SpaceCenterMachine machine : multiblock.machines()) {
            if (machine.type() == SpaceCenterMachine.Type.MINER) depMiners++;
            else depDrillers++;
            if (machine.pauseReason == null) running++;
            if (!multiblock.canOperate(PlanetRegistry.byName(machine.planet), rocketTier)) continue;
            eu += machine.euPerTick();
            if (machine.pauseReason == null) lubricated++;
        }
        String failId = "";
        if (!multiblock.mMachine) failId = "no_structure";
        else if (multiblock.getCheckRecipeResult() != null && !multiblock.getCheckRecipeResult()
            .wasSuccessful()) {
                failId = multiblock.getCheckRecipeResult()
                    .getID();
            }
        boolean active = multiblock.getBaseMetaTileEntity() != null && multiblock.getBaseMetaTileEntity()
            .isActive();

        return rocketTier + ""
            + F
            + eu
            + F
            + running
            + F
            + depMiners
            + F
            + depDrillers
            + F
            + multiblock.totalAvailable(true)
            + F
            + multiblock.totalAvailable(false)
            + F
            + (lubricated * com.futa_gtnh.Config.spaceCenterLubricantPerMachine)
            + F
            + (multiblock.mMachine ? 1 : 0)
            + F
            + failId
            + F
            + (active ? 1 : 0);
    }

    /** storedM0..3 F deployedM0..3 F storedD0..3 F deployedD0..3 */
    private String encodePool() {
        StringBuilder sb = new StringBuilder();
        for (int t = 1; t <= 4; t++) sb.append(multiblock.storedCount(true, t))
            .append(t < 4 ? ',' : ' ');
        sb.append(F);
        for (int t = 1; t <= 4; t++) sb.append(multiblock.deployedCount(true, t))
            .append(t < 4 ? ',' : ' ');
        sb.append(F);
        for (int t = 1; t <= 4; t++) sb.append(multiblock.storedCount(false, t))
            .append(t < 4 ? ',' : ' ');
        sb.append(F);
        for (int t = 1; t <= 4; t++) sb.append(multiblock.deployedCount(false, t))
            .append(t < 4 ? ',' : ' ');
        return sb.toString();
    }

    /** 按「星球,类型,等级,状态」聚合：planet,abbr,type,tier,state,count,sector */
    private String encodeMachines() {
        TreeMap<String, int[]> groups = new TreeMap<>();
        for (SpaceCenterMachine machine : multiblock.machines()) {
            String state;
            if (machine.pauseReason != null) state = machine.pauseReason;
            else if (isDescending(machine)) state = "descend";
            else state = "work";

            PlanetRegistry.PlanetInfo info = PlanetRegistry.byName(machine.planet);
            String abbr = info == null ? "" : info.abbr;
            String key = machine.planet + ","
                + abbr
                + ","
                + (machine.type() == SpaceCenterMachine.Type.MINER ? 0 : 1)
                + ","
                + machine.tier
                + ","
                + state;
            int[] data = groups.computeIfAbsent(key, k -> new int[2]);
            data[0]++;
            if (machine instanceof SpaceCenterMiner miner) data[1] = miner.sector;
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, int[]> entry : groups.entrySet()) {
            if (sb.length() > 0) sb.append(R);
            sb.append(entry.getKey())
                .append(',')
                .append(entry.getValue()[0])
                .append(',')
                .append(entry.getValue()[1]);
        }
        return sb.toString();
    }

    private static boolean isDescending(SpaceCenterMachine machine) {
        if (machine instanceof SpaceCenterMiner miner) return miner.descendRemaining > 0;
        if (machine instanceof SpaceCenterDriller driller) return !driller.atBottom();
        return false;
    }

    // ------------------------------------------------------------------
    // 配置写入（服务端，按仓库可用台数钳制）
    // ------------------------------------------------------------------

    private int configCountRaw(int row) {
        PlanetRegistry.PlanetInfo info = selected();
        if (info == null) return 0;
        MTESpaceMiningCenter.PlanetConfig config = multiblock.configFor(info.dimName, false);
        if (config == null) return 0;
        int[] array = row < 4 ? config.miners : config.drillers;
        return array[row % 4];
    }

    private void applyCount(int row, int value) {
        PlanetRegistry.PlanetInfo info = selected();
        if (info == null) return;
        boolean isMiner = row < 4;
        int tier = (row % 4) + 1;
        MTESpaceMiningCenter.PlanetConfig config = multiblock.configFor(info.dimName, true);
        int[] array = isMiner ? config.miners : config.drillers;
        int current = array[tier - 1];
        int maxAllowed = current + multiblock.availableCount(isMiner, tier);
        array[tier - 1] = SpaceCenterMachine.clamp(value, 0, Math.max(0, maxAllowed));
        multiblock.reconcileMachines();
    }

    private int fluidSelRaw() {
        PlanetRegistry.PlanetInfo info = selected();
        if (info == null) return 0;
        return fluidIndexOf(info, multiblock.selectedFluidKey(info.dimName));
    }

    private void applyFluidSel(int value) {
        PlanetRegistry.PlanetInfo info = selected();
        if (info == null || info.fluids.isEmpty()) return;
        int clamped = SpaceCenterMachine.clamp(value, 0, info.fluids.size() - 1);
        multiblock.configFor(info.dimName, true).fluidKey = info.fluids.get(clamped).Registry;
        for (SpaceCenterMachine machine : multiblock.machines()) {
            if (machine instanceof SpaceCenterDriller driller && machine.planet.equals(info.dimName)) {
                driller.resetRate();
                machine.pauseReason = null;
            }
        }
    }

    // ------------------------------------------------------------------
    // 客户端解码与本地化（全部在客户端执行）
    // ------------------------------------------------------------------

    private String formatHeaderLine(int line) {
        String raw = statusValue.getStringValue();
        if (raw.isEmpty()) return "";
        String[] p = raw.split(String.valueOf(F), -1);
        if (p.length < 11) return "";
        int rocket = parseInt(p[0]);
        long eu = parseLong(p[1]);
        int depM = parseInt(p[3]);
        int depD = parseInt(p[4]);
        int avM = parseInt(p[5]);
        int avD = parseInt(p[6]);
        long lube = parseLong(p[7]);
        boolean structOk = parseInt(p[8]) == 1;
        String failId = p[9];
        boolean active = parseInt(p[10]) == 1;

        if (line == 0) {
            String rocketStr = rocket > 0 ? EnumChatFormatting.AQUA + "T" + rocket + EnumChatFormatting.WHITE
                : EnumChatFormatting.RED + tr("futa_gtnh.space_center.gui.no_rocket") + EnumChatFormatting.WHITE;
            return tr(
                "futa_gtnh.space_center.gui.hdr0",
                rocketStr,
                EnumChatFormatting.YELLOW + formatNumber(eu) + EnumChatFormatting.WHITE,
                EnumChatFormatting.GOLD + formatNumber(lube) + EnumChatFormatting.WHITE);
        }
        String stateStr;
        if (!structOk) {
            stateStr = EnumChatFormatting.RED + tr("futa_gtnh.space_center.gui.hdr_incomplete");
        } else if (active) {
            stateStr = EnumChatFormatting.GREEN + tr("futa_gtnh.space_center.gui.active");
        } else if (!failId.isEmpty()) {
            stateStr = EnumChatFormatting.RED + tr("futa_gtnh.space_center.gui.hdr_stopped");
        } else {
            stateStr = EnumChatFormatting.GRAY + tr("futa_gtnh.space_center.gui.idle");
        }
        return tr("futa_gtnh.space_center.gui.hdr1", depM, depD, avM, avD, stateStr);
    }

    private String planetField(int index, int field) {
        String raw = planetsValue == null ? "" : planetsValue.getStringValue();
        if (raw.isEmpty()) return null;
        String[] rows = raw.split(String.valueOf(R));
        if (index < 0 || index >= rows.length) return null;
        String[] cols = rows[index].split(String.valueOf(F), -1);
        return field < cols.length ? cols[field] : "";
    }

    private ItemStack planetStackAt(int index) {
        String dimName = planetField(index, 0);
        if (dimName == null || dimName.isEmpty()) return null;
        String abbr = planetField(index, 1);
        return resolvePlanetStack(abbr);
    }

    private ItemStack selectedPlanetStack() {
        String raw = configValue.getStringValue();
        if (raw.isEmpty()) return null;
        String[] p = raw.split(String.valueOf(F), -1);
        return p.length > 1 ? resolvePlanetStack(p[1]) : null;
    }

    private static ItemStack resolvePlanetStack(String abbr) {
        if (abbr != null && !abbr.isEmpty()) {
            ItemStack stack = ItemDimensionDisplay.getItem(abbr);
            if (stack != null) return stack;
        }
        return new ItemStack(Blocks.packed_ice);
    }

    private String formatPlanetRowLabel(int index) {
        String dimName = planetField(index, 0);
        if (dimName == null || dimName.isEmpty()) return "";
        String abbr = planetField(index, 1);
        int flags = parseInt(planetField(index, 3));

        String name = planetDisplayName(dimName, abbr);
        String badge;
        if ((flags & 16) == 0) badge = EnumChatFormatting.DARK_RED + "T" + planetField(index, 2);
        else if ((flags & 32) != 0) badge = EnumChatFormatting.DARK_GREEN + tr("futa_gtnh.space_center.gui.badge_on");
        else if ((flags & 8) != 0) badge = EnumChatFormatting.GOLD + tr("futa_gtnh.space_center.gui.badge_cfg");
        else badge = "";

        return cut(name, 8) + (badge.isEmpty() ? "" : " " + badge);
    }

    private void buildPlanetRowTooltip(RichTooltip tooltip, int index) {
        String dimName = planetField(index, 0);
        if (dimName == null || dimName.isEmpty()) return;
        String abbr = planetField(index, 1);
        int tier = parseInt(planetField(index, 2));
        int flags = parseInt(planetField(index, 3));

        tooltip.addLine(EnumChatFormatting.WHITE + planetDisplayName(dimName, abbr) + " (T" + tier + ")");
        if ((flags & 16) == 0) {
            tooltip.addLine(EnumChatFormatting.RED + tr("futa_gtnh.space_center.gui.locked", tier));
        } else if ((flags & 32) != 0) {
            tooltip.addLine(EnumChatFormatting.GREEN + tr("futa_gtnh.space_center.gui.active"));
        } else if ((flags & 8) != 0) {
            tooltip.addLine(EnumChatFormatting.GOLD + tr("futa_gtnh.space_center.gui.paused"));
        } else {
            tooltip.addLine(EnumChatFormatting.GRAY + tr("futa_gtnh.space_center.gui.idle"));
        }
        String fluidsStr = planetField(index, 4);
        if (fluidsStr != null && !fluidsStr.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (String item : fluidsStr.split(";")) {
                int colon = item.indexOf(':');
                String reg = colon >= 0 ? item.substring(0, colon) : item;
                if (sb.length() > 0) sb.append(", ");
                sb.append(fluidLocalizedName(reg));
            }
            tooltip.addLine(EnumChatFormatting.AQUA + tr("futa_gtnh.space_center.gui.tt_oils", sb.toString()));
        }
    }

    private String formatSelectedTitle() {
        String raw = configValue.getStringValue();
        if (raw.isEmpty()) return "";
        String[] p = raw.split(String.valueOf(F), -1);
        if (p.length < 3) return "";
        return planetDisplayName(p[0], p[1]) + " (T" + p[2] + ")";
    }

    private int poolStored(boolean isMiner, int tier) {
        return poolValueAt(isMiner ? 0 : 2, tier - 1);
    }

    private int poolDeployed(boolean isMiner, int tier) {
        return poolValueAt(isMiner ? 1 : 3, tier - 1);
    }

    private int poolAvailable(boolean isMiner, int tier) {
        return Math.max(0, poolStored(isMiner, tier) - poolDeployed(isMiner, tier));
    }

    private int poolValueAt(int section, int idx) {
        String raw = poolValue == null ? "" : poolValue.getStringValue();
        if (raw.isEmpty()) return 0;
        String[] sec = raw.split(String.valueOf(F), -1);
        if (section >= sec.length) return 0;
        String[] nums = sec[section].split(",");
        return idx < nums.length ? parseInt(nums[idx]) : 0;
    }

    private String formatMachineRowCount(boolean isMiner, int tier, int rowIdx) {
        int deployedHere = parseInt(configCount(configValue.getStringValue(), rowIdx));
        int avail = poolAvailable(isMiner, tier);
        String availColor = avail > 0 ? EnumChatFormatting.DARK_GREEN.toString()
            : EnumChatFormatting.DARK_GRAY.toString();
        return ROMAN[tier - 1] + " " + deployedHere + "/" + availColor + avail;
    }

    private String formatWarehouseRow(boolean isMiner, int tier) {
        int stored = poolStored(isMiner, tier);
        int deployed = poolDeployed(isMiner, tier);
        int avail = Math.max(0, stored - deployed);
        String typeName = tr(isMiner ? "futa_gtnh.space_center.gui.miner" : "futa_gtnh.space_center.gui.driller");
        return typeName + " "
            + ROMAN[tier - 1]
            + "  "
            + tr("futa_gtnh.space_center.gui.wh_counts", deployed, avail, stored);
    }

    private static String configCount(String raw, int row) {
        if (raw.isEmpty()) return "0";
        String[] p = raw.split(String.valueOf(F), -1);
        if (p.length < 5) return "0";
        String[] counts = (row < 4 ? p[3] : p[4]).split(",");
        int idx = row % 4;
        return idx < counts.length ? counts[idx].trim() : "0";
    }

    private void buildVeinTooltip(RichTooltip tooltip, String configRaw) {
        String[] p = configRaw.split(String.valueOf(F), -1);
        if (configRaw.isEmpty() || p.length < 7 || p[6].isEmpty()) {
            tooltip.addLine(tr("futa_gtnh.space_center.gui.no_veins"));
            return;
        }
        tooltip.addLine(EnumChatFormatting.GOLD + tr("futa_gtnh.space_center.gui.veins"));
        String[] entries = p[6].split(",");
        long total = 0;
        for (String entry : entries) {
            int sep = entry.lastIndexOf(':');
            if (sep > 0) total += parseInt(entry.substring(sep + 1));
        }
        int shown = 0;
        for (String entry : entries) {
            if (shown++ >= 20) {
                tooltip.addLine(
                    EnumChatFormatting.GRAY + tr("futa_gtnh.space_center.gui.more_veins", entries.length - 20));
                break;
            }
            int sep = entry.lastIndexOf(':');
            if (sep <= 0) continue;
            int w = parseInt(entry.substring(sep + 1));
            long pct = total == 0 ? 0 : Math.round(w * 100D / total);
            tooltip.addLine(materialDisplayName(entry.substring(0, sep)) + " — " + pct + "% (" + w + ")");
        }
    }

    private void buildResetTooltip(RichTooltip tooltip) {
        String raw = configValue.getStringValue();
        if (raw.isEmpty()) return;
        String[] p = raw.split(String.valueOf(F), -1);
        String name = p.length > 1 ? planetDisplayName(p[0], p[1]) : p[0];
        tooltip.addLine(EnumChatFormatting.YELLOW + tr("futa_gtnh.space_center.gui.tt_reset", name));
    }

    private void buildTierTooltip(RichTooltip tooltip, boolean miner, int tier, int rowIdx) {
        int deployedHere = parseInt(configCount(configValue.getStringValue(), rowIdx));
        int avail = poolAvailable(miner, tier);
        int stored = poolStored(miner, tier);
        if (miner) {
            int side = SpaceCenterMachine.minerAreaSide(tier);
            tooltip.addLine(EnumChatFormatting.WHITE + tr("futa_gtnh.space_center.gui.miner") + " " + ROMAN[tier - 1]);
            tooltip.addLine(
                EnumChatFormatting.AQUA + tr(
                    "futa_gtnh.space_center.gui.tt.miner",
                    formatNumber(SpaceCenterMachine.minerEu(tier)),
                    SpaceCenterMachine.minerCycle(tier),
                    side,
                    side,
                    side * side));
        } else {
            int range = SpaceCenterMachine.DRILLER_RANGE_CHUNKS[tier - 1];
            tooltip
                .addLine(EnumChatFormatting.WHITE + tr("futa_gtnh.space_center.gui.driller") + " " + ROMAN[tier - 1]);
            tooltip.addLine(
                EnumChatFormatting.AQUA + tr(
                    "futa_gtnh.space_center.gui.tt.driller",
                    formatNumber(SpaceCenterMachine.drillerEu(tier)),
                    range,
                    range,
                    range * range,
                    com.futa_gtnh.Config.spaceCenterOilYieldFactor));
            int expectedMbPerSec = expectedDrillerMbPerSec(tier);
            if (expectedMbPerSec > 0) {
                tooltip.addLine(
                    EnumChatFormatting.GREEN
                        + tr("futa_gtnh.space_center.gui.tt_driller_rate", formatNumber(expectedMbPerSec)));
            }
        }
        tooltip.addLine(
            EnumChatFormatting.GRAY + tr("futa_gtnh.space_center.gui.tt_pool_line", deployedHere, avail, stored));
    }

    private int expectedDrillerMbPerSec(int tier) {
        String[] selectedFluid = selectedFluidInfo();
        if (selectedFluid == null) return 0;
        int perChunk = parseInt(selectedFluid[1]);
        if (perChunk <= 0) return 0;
        int range = SpaceCenterMachine.DRILLER_RANGE_CHUNKS[tier - 1];
        int perCycle = Math.max(
            1,
            (int) Math.floor(perChunk * (double) range * range * com.futa_gtnh.Config.spaceCenterOilYieldFactor));
        // 8t 周期 -> 每秒 2.5 个周期
        return (int) Math.round(perCycle * 20.0D / 8.0D);
    }

    /** 返回当前选中星球所选油田的 {fluidRegistry, upperBoundPerChunk, index, totalCount}，无则返回 null。 */
    private String[] selectedFluidInfo() {
        String configRaw = configValue.getStringValue();
        String planetsRaw = planetsValue.getStringValue();
        if (configRaw.isEmpty() || planetsRaw.isEmpty()) return null;
        String[] cfg = configRaw.split(String.valueOf(F), -1);
        if (cfg.length < 6) return null;
        int sel = parseInt(cfg[5]);
        for (String row : planetsRaw.split(String.valueOf(R))) {
            String[] f = row.split(String.valueOf(F), -1);
            if (f.length < 5 || !f[0].equals(cfg[0]) || f[4].isEmpty()) continue;
            String[] fluids = f[4].split(";");
            int idx = SpaceCenterMachine.clamp(sel, 0, fluids.length - 1);
            String entry = fluids[idx];
            int colon = entry.indexOf(':');
            String reg = colon >= 0 ? entry.substring(0, colon) : entry;
            String ub = colon >= 0 ? entry.substring(colon + 1) : "0";
            return new String[] { reg, ub, String.valueOf(idx + 1), String.valueOf(fluids.length) };
        }
        return null;
    }

    private FluidStack selectedFluidStack() {
        String[] info = selectedFluidInfo();
        if (info == null) return null;
        Fluid fluid = FluidRegistry.getFluid(info[0]);
        return fluid == null ? null : new FluidStack(fluid, 1000);
    }

    private String formatSelectedFluidLabel() {
        String[] info = selectedFluidInfo();
        if (info == null) return tr("futa_gtnh.space_center.gui.no_field");
        String name = fluidLocalizedName(info[0]);
        int count = parseInt(info[3]);
        String idxTag = count > 1 ? " (" + info[2] + "/" + info[3] + ")" : "";
        return cut(name, 16) + idxTag;
    }

    private void buildOilFieldTooltip(RichTooltip tooltip) {
        String configRaw = configValue.getStringValue();
        String planetsRaw = planetsValue.getStringValue();
        if (configRaw.isEmpty() || planetsRaw.isEmpty()) return;
        String[] cfg = configRaw.split(String.valueOf(F), -1);
        if (cfg.length < 6) return;
        int sel = parseInt(cfg[5]);
        for (String row : planetsRaw.split(String.valueOf(R))) {
            String[] f = row.split(String.valueOf(F), -1);
            if (f.length < 5 || !f[0].equals(cfg[0])) continue;
            if (f[4].isEmpty()) {
                tooltip.addLine(tr("futa_gtnh.space_center.gui.no_field"));
                return;
            }
            tooltip.addLine(EnumChatFormatting.GOLD + tr("futa_gtnh.space_center.gui.tt_oil_header"));
            String[] fluids = f[4].split(";");
            int idx = SpaceCenterMachine.clamp(sel, 0, fluids.length - 1);
            for (int i = 0; i < fluids.length; i++) {
                int colon = fluids[i].indexOf(':');
                String reg = colon >= 0 ? fluids[i].substring(0, colon) : fluids[i];
                int ub = colon >= 0 ? parseInt(fluids[i].substring(colon + 1)) : 0;
                int t4MbSec = (int) Math
                    .round(Math.max(1, Math.floor(ub * 64.0D * com.futa_gtnh.Config.spaceCenterOilYieldFactor)) * 2.5D);
                String prefix = i == idx ? EnumChatFormatting.GREEN + "> " : EnumChatFormatting.GRAY + "  ";
                tooltip.addLine(prefix + fluidLocalizedName(reg) + " (T4: " + formatNumber(t4MbSec) + " mB/s)");
            }
            return;
        }
    }

    private String formatRocketSlotSub() {
        String raw = statusValue.getStringValue();
        if (raw.isEmpty()) return "";
        String[] p = raw.split(String.valueOf(F), -1);
        int tier = p.length > 0 ? parseInt(p[0]) : -1;
        return tier > 0 ? EnumChatFormatting.DARK_GREEN + tr("futa_gtnh.space_center.gui.rocket_ok", tier)
            : EnumChatFormatting.RED + tr("futa_gtnh.space_center.gui.rocket_empty");
    }

    private String formatFooterDiagnostic() {
        String raw = statusValue.getStringValue();
        if (raw.isEmpty()) return "";
        String[] p = raw.split(String.valueOf(F), -1);
        if (p.length < 10) return "";
        if (parseInt(p[8]) == 0) {
            return EnumChatFormatting.RED + tr("futa_gtnh.space_center.gui.diag_structure");
        }
        String failId = p[9];
        if (!failId.isEmpty()) {
            String key = "GT5U.gui.text.recipe_result." + failId;
            String msg = StatCollector.translateToLocal(key);
            return EnumChatFormatting.RED + (msg.equals(key) ? failId : msg);
        }
        return EnumChatFormatting.DARK_GREEN + tr("futa_gtnh.space_center.gui.diag_ok");
    }

    private boolean hasMonitorLine(int line) {
        String raw = machinesValue.getStringValue();
        if (raw.isEmpty()) return line == 0;
        return line < raw.split(String.valueOf(R)).length;
    }

    private String formatMonitorLine(int line) {
        String raw = machinesValue.getStringValue();
        if (raw.isEmpty())
            return line == 0 ? EnumChatFormatting.GRAY + tr("futa_gtnh.space_center.gui.no_machine") : "";
        String[] rows = raw.split(String.valueOf(R));
        if (line >= rows.length) return "";
        String[] f = rows[line].split(",", -1);
        if (f.length < 7) return "";
        String planet = planetDisplayName(f[0], f[1]);
        boolean isMiner = parseInt(f[2]) == 0;
        String type = tr(isMiner ? "futa_gtnh.space_center.gui.miner" : "futa_gtnh.space_center.gui.driller");
        String tier = ROMAN[SpaceCenterMachine.clamp(parseInt(f[3]), 1, 4) - 1];
        String state = f[4];
        String count = f[5];
        String sector = f[6];
        String extra = isMiner ? " [#" + sector + "]" : "";
        return planet + " " + type + tier + " ×" + count + extra + " " + pauseColor(state) + stateName(state);
    }

    private static String pauseColor(String state) {
        if ("work".equals(state)) return EnumChatFormatting.GREEN.toString();
        if ("descend".equals(state)) return EnumChatFormatting.AQUA.toString();
        return SpaceCenterMachine.PAUSE_AREA_EXHAUSTED.equals(state) ? EnumChatFormatting.RED.toString()
            : EnumChatFormatting.GOLD.toString();
    }

    private static String stateName(String state) {
        String key = "futa_gtnh.space_center.gui.state." + state;
        String localized = StatCollector.translateToLocal(key);
        return localized.equals(key) ? state : localized;
    }

    private static String fluidLocalizedName(String registryName) {
        Fluid fluid = FluidRegistry.getFluid(registryName);
        return fluid == null ? registryName : fluid.getLocalizedName(new FluidStack(fluid, 1000));
    }

    private static String materialDisplayName(String internalName) {
        IOreMaterial material = IOreMaterial.findMaterial(internalName);
        if (material == null) return internalName;
        String localized = material.getLocalizedName();
        return localized == null || localized.isEmpty() ? internalName : localized;
    }

    static String planetDisplayName(String dimName, String abbr) {
        if (abbr != null && !abbr.isEmpty() && DimensionHelper.ABBR_TO_INTERNAL.containsKey(abbr)) {
            String fullName = DimensionHelper.getFullName(abbr);
            String key = DimensionHelper.getDimUnlocalizedName(fullName);
            if (StatCollector.canTranslate(key)) {
                return StatCollector.translateToLocal(key);
            }
        }
        String key = "futa_gtnh.space_center.planet." + dimName;
        String localized = StatCollector.translateToLocal(key);
        if (localized.equals(key)) {
            return dimName.isEmpty() ? ""
                : dimName.substring(0, 1)
                    .toUpperCase() + dimName.substring(1);
        }
        return localized;
    }

    private static String tr(String key, Object... args) {
        String pattern = StatCollector.translateToLocal(key);
        if (args.length == 0) return pattern;
        try {
            return String.format(pattern, args);
        } catch (IllegalFormatException e) {
            return pattern + " " + java.util.Arrays.toString(args);
        }
    }

    private static String cut(String text, int maxChars) {
        return text.length() <= maxChars ? text : text.substring(0, Math.max(1, maxChars - 1)) + "…";
    }

    private static int parseInt(String value) {
        if (value == null || value.isEmpty()) return 0;
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static long parseLong(String value) {
        if (value == null || value.isEmpty()) return 0L;
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }
}
