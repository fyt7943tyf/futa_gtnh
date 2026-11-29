package com.futa_gtnh.mixins;

import java.io.InputStream;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.launchwrapper.Launch;

import org.spongepowered.asm.lib.ClassReader;
import org.spongepowered.asm.lib.Type;
import org.spongepowered.asm.lib.tree.ClassNode;
import org.spongepowered.asm.lib.tree.FieldNode;
import org.spongepowered.asm.lib.tree.MethodNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import cpw.mods.fml.common.Loader;

/**
 * 让本模组的 mixin 在「没装匠魂」时安静地不生效。
 *
 * <p>
 * 本项目对匠魂是<b>可选联动</b>（{@code compileOnly}，见 dependencies.gradle），
 * 而混入的目标 {@code tconstruct.tools.logic.CraftingStationLogic} 在缺席时根本不存在。
 * 默认行为是整个 mixin 配置加载失败并抛错 —— 那是「装了匠魂才玩得转」的写法，
 * 对一个主打共享存储的模组来说太重了。这里在应用之前先问一句「匠魂在不在」，
 * 不在就直接跳过，玩家的游戏该怎么跑还怎么跑。
 *
 * <p>
 * 判定用两个来源，任何一个成立就算在场：
 * <ol>
 * <li>FML 的模组列表（正常启动时最权威）；</li>
 * <li>启动类加载器里能不能找到目标类（模组列表还没建好的极早期阶段兜底，
 * 以及开发环境里 -dev jar 直接挂在 classpath 上的情况）。</li>
 * </ol>
 * 结果只在「在场」时缓存：不在场时不缓存，避免在模组列表就绪之前把
 * 「暂时还没发现」误判成永久缺席。
 */
public class FutaGtnhMixinPlugin implements IMixinConfigPlugin {

    /** 匠魂里最能代表「这个模组在」的一个类。 */
    private static final String TCONSTRUCT_PROBE = "tconstruct.tools.logic.CraftingStationLogic";

    /** LootGames 里最能代表「这个模组在」的一个类。 */
    private static final String LOOTGAMES_PROBE = "ru.timeconqueror.lootgames.api.block.GameMasterBlock";

    /** lootgames 目标的 mixin 全部收在这个子包里，按包前缀分流探测。 */
    private static final String LOOTGAMES_MIXIN_PACKAGE = "com.futa_gtnh.mixins.lootgames.";

    /** NEI 自动合成库存统计的可选目标。 */
    private static final String NEI_MIXIN = "com.futa_gtnh.mixins.MixinAutoCraftingManager";

    /** NEI 的探测类。 */
    private static final String NEI_PROBE = "codechicken.nei.recipe.AutoCraftingManager";

    /**
     * 目标是原版类、任何时候都该生效的 mixin。
     *
     * <p>
     * 其余的 mixin 都针对可选依赖（匠魂 / LootGames），缺席时要整组跳过 —— 见
     * {@link #shouldApplyMixin} 的分流逻辑。新加原版目标的 mixin 记得
     * 把类名登记进来，否则可选依赖缺席的环境里它会被一起跳掉。
     */
    private static final Set<String> VANILLA_TARGET_MIXINS = new HashSet<>(
        Arrays.asList(
            "MixinBlockReed",
            "MixinEntityItem",
            "MixinEntityPlayer",
            "MixinEntityPlayerMP",
            "MixinEntityPlayerSP",
            "MixinEntityRenderer"));

    private static boolean present;

    private static boolean lootgamesPresent;

    private static boolean neiPresent;

    private static Boolean gtswnCompatible;

    /**
     * GTSWN versions whose quantum node / terminal / incorporation internals have been reviewed and run-tested
     * against these hooks. Anything else is left alone: GTSWN's bridge and permission code changes between
     * releases, and a silent mismatch here would let the public network bypass its checks.
     */
    private static final Set<String> GTSWN_TESTED_VERSIONS = new HashSet<>(Arrays.asList("1.8.8", "2.1.18"));

    /** Class → members the GTSWN mixins shadow or inject into (name, argument count; -1 = field). */
    private static final String[][] GTSWN_REQUIRED_MEMBERS = {
        { "com/miaokatze/gtswn/common/tile/TileEntityNetworkQuantumNode", "anchorDim", "-1" },
        { "com/miaokatze/gtswn/common/tile/TileEntityNetworkQuantumNode", "anchorX", "-1" },
        { "com/miaokatze/gtswn/common/tile/TileEntityNetworkQuantumNode", "anchorY", "-1" },
        { "com/miaokatze/gtswn/common/tile/TileEntityNetworkQuantumNode", "anchorZ", "-1" },
        { "com/miaokatze/gtswn/common/tile/TileEntityNetworkQuantumNode", "getProxy", "0" },
        { "com/miaokatze/gtswn/common/tile/TileEntityNetworkQuantumNode", "destroyBridgeConnection", "0" },
        { "com/miaokatze/gtswn/common/tile/TileEntityNetworkQuantumNode", "maintainConnection", "0" },
        { "com/miaokatze/gtswn/common/tile/TileEntityNetworkQuantumNode", "getOfflineReasonKey", "0" },
        { "com/miaokatze/gtswn/common/tile/TileEntityNetworkQuantumNode", "tryConnect", "0" },
        { "com/miaokatze/gtswn/common/tile/TileEntityNetworkQuantumNode", "setAnchor", "4" },
        { "com/miaokatze/gtswn/common/tile/TileEntityNetworkQuantumNode", "checkNetworkOverload", "0" },
        { "com/miaokatze/gtswn/common/items/ItemNetworkQuantumTerminal", "onItemUseFirst", "10" },
        { "com/miaokatze/gtswn/common/items/ItemNetworkQuantumTerminal", "clearAnchor", "1" },
        { "com/miaokatze/gtswn/common/items/ItemNetworkQuantumTerminal", "getAnchor", "1" },
        { "com/miaokatze/gtswn/common/quantum/QuantumControllerEventHandler", "setValidSidesIfChanged", "2" },
        // Quantum incorporation exists from GTSWN 2.x only; it is checked when that class is present.
        { "com/miaokatze/gtswn/common/quantum/QuantumIncorporationRegistry", "add", "6", "optional" },
        { "com/miaokatze/gtswn/common/quantum/QuantumIncorporationRegistry", "maintain", "2", "optional" } };

    private static ClassNode readSkeleton(String internalName) throws Exception {
        try (InputStream source = Launch.classLoader.getResourceAsStream(internalName + ".class")) {
            if (source == null) return null;
            ClassNode node = new ClassNode();
            new ClassReader(source)
                .accept(node, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            return node;
        }
    }

    /** Returns the first required member that is missing from the installed GTSWN, or null when all are present. */
    private static String missingGtswnMember() throws Exception {
        Map<String, ClassNode> cache = new HashMap<>();
        for (String[] required : GTSWN_REQUIRED_MEMBERS) {
            ClassNode node = cache.get(required[0]);
            if (node == null) {
                node = readSkeleton(required[0]);
                if (node == null) {
                    if (required.length > 3) continue;
                    return required[0];
                }
                cache.put(required[0], node);
            }
            int args = Integer.parseInt(required[2]);
            boolean found = false;
            if (args < 0) {
                for (FieldNode field : node.fields) found |= required[1].equals(field.name);
            } else {
                for (MethodNode method : node.methods)
                    found |= required[1].equals(method.name) && Type.getArgumentTypes(method.desc).length == args;
            }
            if (!found) return required[0] + "#" + required[1];
        }
        return null;
    }

    /** Read the version constant without loading the optional mod or bypassing newer security implementations. */
    private static boolean gtswnCompatible() {
        if (gtswnCompatible != null) return gtswnCompatible;
        if (Launch.classLoader == null) return false;
        try {
            ClassNode tags = readSkeleton("com/miaokatze/gtswn/Tags");
            if (tags == null) return false;
            for (FieldNode field : tags.fields) {
                if (!"VERSION".equals(field.name)) continue;
                String version = String.valueOf(field.value);
                if (version.startsWith("v")) version = version.substring(1);
                if (!GTSWN_TESTED_VERSIONS.contains(version)) {
                    org.apache.logging.log4j.LogManager.getLogger("futa_gtnh")
                        .warn(
                            "Public ME quantum integration supports GTSWN {}; integration disabled for {}",
                            GTSWN_TESTED_VERSIONS,
                            field.value);
                    return gtswnCompatible = false;
                }
                String missing = missingGtswnMember();
                if (missing != null) {
                    org.apache.logging.log4j.LogManager.getLogger("futa_gtnh")
                        .warn(
                            "GTSWN {} is a tested version but {} is missing; public ME quantum integration disabled",
                            field.value,
                            missing);
                    return gtswnCompatible = false;
                }
                org.apache.logging.log4j.LogManager.getLogger("futa_gtnh")
                    .info("Public ME quantum integration enabled for GTSWN {}", field.value);
                return gtswnCompatible = true;
            }
        } catch (Exception error) {
            org.apache.logging.log4j.LogManager.getLogger("futa_gtnh")
                .warn("Unable to verify optional GTSWN quantum integration version", error);
        }
        return false;
    }

    private static Boolean gtswnConnectBudgetAvailable;

    /**
     * GTSWN 量子节点建连预算上限只依赖 TileEntityNetworkQuantumNode#hasConnectionBudget()Z 本身，
     * 不受公共 ME 跨版本白名单限制；若上游未来改为配置项移除常量，Mixin 上的 require = 0 会静默失效。
     */
    private static boolean gtswnConnectBudgetAvailable() {
        if (gtswnConnectBudgetAvailable != null) return gtswnConnectBudgetAvailable;
        if (Launch.classLoader == null) return false;
        try {
            ClassNode node = readSkeleton("com/miaokatze/gtswn/common/tile/TileEntityNetworkQuantumNode");
            if (node == null) return gtswnConnectBudgetAvailable = false;
            if (hasMinerMeMethod(node, "hasConnectionBudget", "()Z")) {
                org.apache.logging.log4j.LogManager.getLogger("futa_gtnh")
                    .info("GTSWN quantum node connect budget mixin enabled");
                return gtswnConnectBudgetAvailable = true;
            }
            return gtswnConnectBudgetAvailable = false;
        } catch (Exception error) {
            org.apache.logging.log4j.LogManager.getLogger("futa_gtnh")
                .warn("Unable to inspect GTSWN QuantumNode connect budget; mixin disabled", error);
            return gtswnConnectBudgetAvailable = false;
        }
    }

    private static Boolean mmGtswnExchangeCoverCompatible;

    private static final String[][] MM_GTSWN_EXCHANGE_REQUIRED_MEMBERS = {
        { "com/recursive_pineapple/matter_manipulator/common/building/GTAnalysisResult", "migrate", "()V" },
        { "com/recursive_pineapple/matter_manipulator/common/building/GTAnalysisResult", "clone",
            "()Lcom/recursive_pineapple/matter_manipulator/common/building/GTAnalysisResult;" },
        { "com/recursive_pineapple/matter_manipulator/common/building/GTAnalysisResult", "installCover",
            "(Lcom/recursive_pineapple/matter_manipulator/common/building/BlockAnalyzer$IBlockApplyContext;Lgregtech/api/interfaces/tileentity/IGregTechTileEntity;Lnet/minecraftforge/common/util/ForgeDirection;Lcom/recursive_pineapple/matter_manipulator/common/building/CoverData;)V" },
        { "com/miaokatze/gtswn/common/covers/GTswn_Cover_EnergyWireless", "configure", "(II)V" },
        { "com/miaokatze/gtswn/common/covers/GTswnCoverWirelessBase", "registerIntoNodeIndex", "()Z" } };

    private static boolean mmGtswnExchangeCoverCompatible() {
        if (mmGtswnExchangeCoverCompatible != null) return mmGtswnExchangeCoverCompatible;
        if (Launch.classLoader == null) return false;
        try {
            Map<String, ClassNode> cache = new HashMap<>();
            for (String[] required : MM_GTSWN_EXCHANGE_REQUIRED_MEMBERS) {
                ClassNode node = cache.get(required[0]);
                if (node == null) {
                    node = readSkeleton(required[0]);
                    if (node == null) return mmGtswnExchangeCoverCompatible = false;
                    cache.put(required[0], node);
                }
                if (!hasMinerMeMethod(node, required[1], required[2])) {
                    org.apache.logging.log4j.LogManager.getLogger("futa_gtnh")
                        .warn(
                            "MM-GTSWN exchange cover hook skipped because {}#{}{} is missing",
                            required[0],
                            required[1],
                            required[2]);
                    return mmGtswnExchangeCoverCompatible = false;
                }
            }
            return mmGtswnExchangeCoverCompatible = true;
        } catch (Exception error) {
            org.apache.logging.log4j.LogManager.getLogger("futa_gtnh")
                .warn("Unable to inspect MM/GTSWN exchange cover classes; compatibility hook disabled", error);
            return mmGtswnExchangeCoverCompatible = false;
        }
    }

    private static Boolean bioVatNeedsVerticalFix;

    /**
     * Bacterial Vat only lacks a Y offset for its fluid area while it has getXDir/getZDir but no getYDir.
     * If upstream adds getYDir (or removes the helpers) the hook is skipped so the offset is never applied twice.
     */
    private static boolean bioVatNeedsVerticalFix() {
        if (bioVatNeedsVerticalFix != null) return bioVatNeedsVerticalFix;
        if (Launch.classLoader == null) return false;
        try {
            ClassNode vat = readSkeleton("bartworks/common/tileentities/multis/MTEBioVat");
            if (vat == null) return false;
            boolean x = false, z = false, y = false;
            for (MethodNode method : vat.methods) {
                x |= "getXDir".equals(method.name);
                z |= "getZDir".equals(method.name);
                y |= "getYDir".equals(method.name);
            }
            return bioVatNeedsVerticalFix = x && z && !y;
        } catch (Exception error) {
            org.apache.logging.log4j.LogManager.getLogger("futa_gtnh")
                .warn("Unable to inspect Bacterial Vat; vertical-facing fix disabled", error);
            return false;
        }
    }

    private static Boolean drillerRadiusSystemPresent;

    /**
     * The 采矿场 area multiplier writes the private chunk-radius config, so the mixin only applies to a GT
     * whose MTEOreDrillingPlantBase carries the chunk radius system (config field + adjustChunkRadius cleanup).
     * Older GT skips the mixin and the cover's selection degrades to a no-op via the duck-interface probe.
     */
    private static boolean drillerRadiusSystemPresent() {
        if (drillerRadiusSystemPresent != null) return drillerRadiusSystemPresent;
        if (Launch.classLoader == null) return false;
        try {
            ClassNode driller = readSkeleton("gregtech/common/tileentities/machines/multi/MTEOreDrillingPlantBase");
            if (driller == null) return false;
            boolean field = false, method = false;
            for (FieldNode member : driller.fields) field |= "chunkRadiusConfig".equals(member.name);
            for (MethodNode member : driller.methods) method |= "adjustChunkRadius".equals(member.name);
            return drillerRadiusSystemPresent = field && method;
        } catch (Exception error) {
            org.apache.logging.log4j.LogManager.getLogger("futa_gtnh")
                .warn("Unable to inspect 采矿场; area multiplier disabled", error);
            return false;
        }
    }

    private static Boolean minerMeOutputCompatible;

    private static boolean minerMeOutputCompatible() {
        if (minerMeOutputCompatible != null) return minerMeOutputCompatible;
        if (Launch.classLoader == null) return false;
        String outputMe = "gregtech/common/tileentities/machines/outputme/";
        String providerName = outputMe + "base/MTEHatchOutputMEBase";
        String cacheName = outputMe + "util/AECacheCounter";
        String environmentName = providerName + "$Environment";
        try {
            ClassNode bus = readSkeleton(outputMe + "MTEHatchOutputBusME");
            ClassNode provider = readSkeleton(providerName);
            ClassNode cache = readSkeleton(cacheName);
            ClassNode environment = readSkeleton(environmentName);
            if (bus == null || provider == null || cache == null || environment == null) return false;
            return minerMeOutputCompatible = hasMinerMeField(bus, "provider", "L" + providerName + ";")
                && hasMinerMeField(provider, "cache", "L" + cacheName + ";")
                && hasMinerMeField(provider, "env", "L" + environmentName + ";")
                && hasMinerMeMethod(provider, "flushCachedStack", "()V")
                && hasMinerMeMethod(cache, "isEmpty", "()Z")
                && hasMinerMeMethod(cache, "updateAll", "(L" + cacheName + "$EntryProcessor;)V")
                && hasMinerMeMethod(environment, "dispatchMarkDirty", "()V");
        } catch (Exception error) {
            org.apache.logging.log4j.LogManager.getLogger("futa_gtnh")
                .warn("Unable to inspect GregTech ME output bus; wireless cache drain disabled", error);
            return false;
        }
    }

    private static boolean hasMinerMeField(ClassNode node, String name, String descriptor) {
        for (FieldNode field : node.fields) {
            if (name.equals(field.name) && descriptor.equals(field.desc)) return true;
        }
        return false;
    }

    private static boolean hasMinerMeMethod(ClassNode node, String name, String descriptor) {
        for (MethodNode method : node.methods) {
            if (name.equals(method.name) && descriptor.equals(method.desc)) return true;
        }
        return false;
    }

    private static Boolean neoEcoAeUploadCompatible;

    private static final String[][] NEO_ECO_AE_REQUIRED_MEMBERS = {
        { "cn/dancingsnow/neoecoae/platform/gt/upload/GtCircuits", "normalizeForRecipe",
            "(Lnet/minecraft/item/ItemStack;)Lnet/minecraft/item/ItemStack;" },
        { "cn/dancingsnow/neoecoae/platform/gt/upload/GtCircuits", "unwrap",
            "(Lnet/minecraft/item/ItemStack;)Lnet/minecraft/item/ItemStack;" },
        { "cn/dancingsnow/neoecoae/platform/gt/upload/GtRecipeVerifier", "ratio",
            "(Lgregtech/api/util/GTRecipe;Lcn/dancingsnow/neoecoae/platform/gt/upload/GtRecipeVerifier$Pattern;)Lcn/dancingsnow/neoecoae/platform/gt/upload/GtRecipeVerifier$Verdict;" },
        { "cn/dancingsnow/neoecoae/platform/gt/upload/GtRecipeVerifier", "sameItem",
            "(Lnet/minecraft/item/ItemStack;Lnet/minecraft/item/ItemStack;)Z" },
        { "cn/dancingsnow/neoecoae/platform/gt/upload/GtPatternRoutes", "evaluate",
            "(Lcn/dancingsnow/neoecoae/platform/gt/upload/GtRecipeVerifier$Cache;Lcn/dancingsnow/neoecoae/platform/gt/upload/GtPatternRoutes$Route;Lcn/dancingsnow/neoecoae/crafting/upload/PatternContext;Ljava/lang/String;Lnet/minecraft/item/ItemStack;Lnet/minecraft/item/ItemStack;ZZ)Lcn/dancingsnow/neoecoae/platform/gt/upload/GtPatternRoutes$Candidate;" },
        { "cn/dancingsnow/neoecoae/compat/proghatches/upload/ProgrammableHatchUpload", "unwrap",
            "(Lnet/minecraft/item/ItemStack;)Lnet/minecraft/item/ItemStack;" },
        { "cn/dancingsnow/neoecoae/compat/proghatches/upload/ProgrammableHatchUpload", "isProgrammingInput",
            "(Ljava/lang/Object;)Z" } };

    private static boolean neoEcoAeUploadCompatible() {
        if (neoEcoAeUploadCompatible != null) return neoEcoAeUploadCompatible;
        if (Launch.classLoader == null) return false;
        try {
            Map<String, ClassNode> cache = new HashMap<>();
            for (String[] required : NEO_ECO_AE_REQUIRED_MEMBERS) {
                ClassNode node = cache.get(required[0]);
                if (node == null) {
                    node = readSkeleton(required[0]);
                    if (node == null) return neoEcoAeUploadCompatible = false;
                    cache.put(required[0], node);
                }
                if (!hasMinerMeMethod(node, required[1], required[2])) {
                    org.apache.logging.log4j.LogManager.getLogger("futa_gtnh")
                        .warn(
                            "NeoECOAE upload hook skipped because {}#{}{} is missing",
                            required[0],
                            required[1],
                            required[2]);
                    return neoEcoAeUploadCompatible = false;
                }
            }
            return neoEcoAeUploadCompatible = true;
        } catch (Exception error) {
            org.apache.logging.log4j.LogManager.getLogger("futa_gtnh")
                .warn("Unable to inspect NeoECOAE upload classes; compatibility hooks disabled", error);
            return false;
        }
    }

    private static boolean tinkersPresent() {
        if (present) return true;

        try {
            if (Loader.isModLoaded("TConstruct")) {
                present = true;
                return true;
            }
        } catch (Throwable ignored) {
            // 启动早期 Loader 还没准备好：走下面的类查找
        }

        try {
            if (Launch.classLoader != null
                && Launch.classLoader.getResource(TCONSTRUCT_PROBE.replace('.', '/') + ".class") != null) {
                present = true;
                return true;
            }
        } catch (Throwable ignored) {
            // 拿不到类加载器（理论上不会）：当作缺席
        }

        return false;
    }

    /** 和 {@link #tinkersPresent()} 同一套两来源判定，只是换了个探测类。 */
    private static boolean lootgamesPresent() {
        if (lootgamesPresent) return true;

        try {
            if (Loader.isModLoaded("lootgames")) {
                lootgamesPresent = true;
                return true;
            }
        } catch (Throwable ignored) {
            // 同上：启动早期兜底走类查找
        }

        try {
            if (Launch.classLoader != null
                && Launch.classLoader.getResource(LOOTGAMES_PROBE.replace('.', '/') + ".class") != null) {
                lootgamesPresent = true;
                return true;
            }
        } catch (Throwable ignored) {
            // 同上
        }

        return false;
    }

    /** NEI 是可选依赖；缺席时不能让客户端 mixin 配置去解析 NEI 类。 */
    private static boolean neiPresent() {
        if (neiPresent) return true;

        try {
            if (Loader.isModLoaded("NotEnoughItems")) {
                neiPresent = true;
                return true;
            }
        } catch (Throwable ignored) {
            // 启动早期走类查找兜底
        }

        try {
            if (Launch.classLoader != null
                && Launch.classLoader.getResource(NEI_PROBE.replace('.', '/') + ".class") != null) {
                neiPresent = true;
                return true;
            }
        } catch (Throwable ignored) {
            // 缺席时保持 false
        }

        return false;
    }

    @Override
    public void onLoad(String mixinPackage) {
        com.llamalad7.mixinextras.MixinExtrasBootstrap.init();
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if ("com.futa_gtnh.mixins.MixinGtswnQuantumConnectBudget".equals(mixinClassName)) {
            return gtswnConnectBudgetAvailable();
        }
        if (mixinClassName.startsWith("com.futa_gtnh.mixins.MixinGtswn")) {
            return Launch.classLoader != null
                && Launch.classLoader.getResource(targetClassName.replace('.', '/') + ".class") != null
                && gtswnCompatible();
        }
        if ("com.futa_gtnh.mixins.MixinMmGtswnExchangeCover".equals(mixinClassName)) {
            return mmGtswnExchangeCoverCompatible();
        }
        if ("com.futa_gtnh.mixins.MixinAgricarnation".equals(mixinClassName)) {
            return Launch.classLoader != null && Launch.classLoader
                .getResource("vazkii/botania/common/block/subtile/functional/SubTileAgricarnation.class") != null;
        }
        if ("com.futa_gtnh.mixins.MixinCosmeticArmorInventoryClient".equals(mixinClassName)) {
            return Launch.classLoader != null
                && Launch.classLoader.getResource("lain/mods/cos/client/InventoryManagerClient.class") != null;
        }
        // GregTech is required by this mod; this hook must not depend on optional TinkersConstruct.
        if ("com.futa_gtnh.mixins.MixinProspectingPacket".equals(mixinClassName)) return true;
        if ("com.futa_gtnh.mixins.MixinGTPump".equals(mixinClassName)) return true;
        if ("com.futa_gtnh.mixins.MixinGtStockingBus".equals(mixinClassName)) return true;
        if ("com.futa_gtnh.mixins.MixinGtStockingHatch".equals(mixinClassName)) return true;
        if ("com.futa_gtnh.mixins.MixinGtMultiBlockRecipeCheck".equals(mixinClassName)) return true;
        if ("com.futa_gtnh.mixins.MixinBioVatVerticalFacing".equals(mixinClassName)) return bioVatNeedsVerticalFix();
        if ("com.futa_gtnh.mixins.MixinMTEOreDrillingPlantBase".equals(mixinClassName))
            return drillerRadiusSystemPresent();
        if ("com.futa_gtnh.mixins.MixinMinerMeOutputBus".equals(mixinClassName)
            || "com.futa_gtnh.mixins.MixinMinerMeOutputProvider".equals(mixinClassName))
            return minerMeOutputCompatible();
        if (mixinClassName.startsWith("com.futa_gtnh.mixins.MixinNeoEcoAe")) return neoEcoAeUploadCompatible();
        if ("com.futa_gtnh.mixins.MixinAeStorageBusSupply".equals(mixinClassName)) return true;
        if ("com.futa_gtnh.mixins.MixinAeNetworkMonitorSupply".equals(mixinClassName)) return true;
        if ("com.futa_gtnh.mixins.MixinAeNetworkInventorySupply".equals(mixinClassName)) return true;
        if ("com.futa_gtnh.mixins.MixinAeFluidStackNbt".equals(mixinClassName)) return true;
        if ("com.futa_gtnh.mixins.MixinAeItemDefIdentity".equals(mixinClassName)) return true;
        if ("com.futa_gtnh.mixins.MixinAeItemStackIdentity".equals(mixinClassName)) return true;
        if ("com.futa_gtnh.mixins.MixinAeCellContents".equals(mixinClassName)) return true;
        if (mixinClassName.startsWith("com.futa_gtnh.mixins.MixinShimmerGT")) return true;
        if (NEI_MIXIN.equals(mixinClassName)) return neiPresent();
        // lootgames 目标的 mixin：装了 lootgames 才应用，没装连碰都不碰
        if (mixinClassName.startsWith(LOOTGAMES_MIXIN_PACKAGE)) return lootgamesPresent();
        // 原版目标的 mixin（俯瞰远程 GUI 的距离校验放宽等）无条件生效
        String simpleName = mixinClassName.substring(mixinClassName.lastIndexOf('.') + 1);
        if (VANILLA_TARGET_MIXINS.contains(simpleName)) return true;
        // 其余的只针对匠魂；匠魂不在就没有任何东西可混入
        return tinkersPresent();
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
