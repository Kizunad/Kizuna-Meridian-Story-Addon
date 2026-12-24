package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.fabric.mixin.GraveTemplateAccessor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.network.chat.ResolutionContext;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.storage.TagValueInput;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 开服时在后台把铺设要走的类先载好（12-07 实测：擂台第一次落营火、告示牌，整地第一次开活，
 * 单刻 8–10 ms 全花在读 jar、定义类、连 lambda 上）。
 * 两件事：本模组服务端的类全部定义一遍；模板里每种方块实体在一个不挂世界的实例上读一遍数据，
 * 把原版那几个方块实体类和它们的编解码器连好。都在后台线程，主线程铺设时就不再头一回载类。
 */
final class ClassWarmup {
    private static final Logger LOGGER = LoggerFactory.getLogger("meridian_story");
    private static final String PACKAGE = "dev/kizuna/meridian/story/fabric/";
    private static final Set<BlockEntityType<?>> WARMED = ConcurrentHashMap.newKeySet();
    private static final Set<BlockState> TICKED = ConcurrentHashMap.newKeySet();
    /** 告示牌预热读多少遍：一遍十几次文字解码，几百遍够 JIT 编译。 */
    private static final int SIGN_ROUNDS = 400;

    private ClassWarmup() { }

    /** 本模组服务端的类（不含客户端和混入）全部定义一遍；不跑静态初始化。 */
    static void classes() {
        long began = System.nanoTime();
        var loader = ClassWarmup.class.getClassLoader();
        var names = new ArrayList<String>();
        var mod = FabricLoader.getInstance().getModContainer("meridian_story");
        if (mod.isEmpty()) {
            return;
        }
        for (Path root : mod.get().getRootPaths()) {
            Path folder = root.resolve(PACKAGE);
            if (!Files.isDirectory(folder)) {
                continue;
            }
            try (var files = Files.walk(folder)) {
                files.map(path -> folder.relativize(path).toString().replace('\\', '/'))
                        .filter(name -> name.endsWith(".class") && !name.startsWith("client/") && !name.startsWith("mixin/"))
                        .forEach(name -> names.add((PACKAGE + name.substring(0, name.length() - 6)).replace('/', '.')));
            } catch (Exception error) {
                LOGGER.debug("预载类：列 {} 失败", folder, error);
            }
        }
        int loaded = 0;
        for (String name : names) {
            try {
                Class.forName(name, false, loader);
                loaded++;
            } catch (Throwable error) {
                LOGGER.debug("预载类：{} 没载上", name, error);
            }
        }
        for (String name : List.of("it.unimi.dsi.fastutil.longs.LongArrayList", "it.unimi.dsi.fastutil.longs.LongOpenHashSet",
                "it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap", "it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue",
                "dev.kizuna.meridian.story.server.PavingBudget", "dev.kizuna.meridian.story.server.PavingBudget$Clock",
                "dev.kizuna.meridian.story.server.PavingBudget$Limits", "dev.kizuna.meridian.story.server.PavingBudget$Carry",
                // 12-08 丘陵 GameTest：头一回给方块实体挂刷新器，主线程现载这两个原版类，单刻多 1.4 ms。
                "net.minecraft.world.level.chunk.LevelChunk$BoundTickingBlockEntity",
                "net.minecraft.world.level.chunk.LevelChunk$RebindableTickingBlockEntityWrapper")) {
            try {
                Class.forName(name, true, loader);
            } catch (Throwable ignored) {
                // 少一个不碍事，只是那一刻慢一点
            }
        }
        LOGGER.info("预载类：{} 个，用了 {} ms", loaded, (System.nanoTime() - began) / 1_000_000);
    }

    /**
     * 头一个玩家进服要用的原版类（12-24 实测：进服那一刻约四分之三的采样停在载类和静态初始化，最重的是
     * {@code GameProtocols} 拼整张收发包表）。单刻三四秒 CPU，机器忙时拖到十几秒，所以开服时就在后台载好。
     */
    static void joining() {
        long began = System.nanoTime();
        var loader = ClassWarmup.class.getClassLoader();
        for (String name : List.of("net.minecraft.network.Connection", "net.minecraft.network.protocol.game.GameProtocols",
                "net.minecraft.util.HashOps", "net.minecraft.world.inventory.InventoryMenu",
                "net.minecraft.server.PlayerAdvancements", "net.minecraft.stats.ServerStatsCounter",
                "net.minecraft.server.network.ServerGamePacketListenerImpl", "net.minecraft.server.level.ServerPlayer",
                "dev.kizuna.backpack3d.service.TransferService")) {
            try {
                Class.forName(name, true, loader);
            } catch (Throwable error) {
                LOGGER.warn("预载进服用的类：{} 没载上", name, error);
            }
        }
        LOGGER.info("预载进服用的类，用了 {} ms", (System.nanoTime() - began) / 1_000_000);
    }

    /** 模板里每种方块实体，在不挂世界的实例上读一遍模板带的数据；同一种只读一次。 */
    static void entities(StructureTemplate template, HolderLookup.Provider registries, net.minecraft.world.level.Level level) {
        var palettes = ((GraveTemplateAccessor) template).meridianStory$palettes();
        if (palettes.isEmpty()) {
            return;
        }
        for (var cell : palettes.getFirst().blocks()) {
            if (cell.nbt() == null || !(cell.state().getBlock() instanceof EntityBlock block)) {
                continue;
            }
            try {
                var entity = block.newBlockEntity(BlockPos.ZERO, cell.state());
                if (entity == null || !WARMED.add(entity.getType())) {
                    continue;
                }
                entity.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, cell.nbt()));
                // 12-08 丘陵 GameTest：头一回落营火，LevelChunk.updateBlockEntityTicker 里 CampfireBlock.getTicker 现连 lambda，单刻 9 ms。
                // getTicker 只看世界是不是客户端、拼一个刷新器，不动世界；这里先连好。
                if (level != null && TICKED.add(cell.state())) {
                    cell.state().getTicker(level, entity.getType());
                }
                if (level != null && entity instanceof net.minecraft.world.level.block.entity.SignBlockEntity) {
                    signs(block, cell, registries, level);
                }
            } catch (Throwable error) {
                LOGGER.debug("预读方块实体：{} 没读上", cell.state(), error);
            }
        }
    }

    /**
     * 告示牌反复读到 JIT 编译好：一块牌子正反八行，每行走一整套文字解码器，只读过一遍时还是解释执行，
     * 主线程上落一块就 2–4 ms（12-11 整仓：擂台落格一刻 3.15、4.91 ms，采样都停在读牌子里）。
     * 挂上世界才走逐行解析那一段；只是记下世界是谁，实例不进世界，读完就扔。
     */
    private static void signs(EntityBlock block, StructureTemplate.StructureBlockInfo cell, HolderLookup.Provider registries,
                              net.minecraft.world.level.Level level) {
        long began = System.nanoTime();
        long first = 0;
        long last = 0;
        for (int round = 0; round < SIGN_ROUNDS; round++) {
            long at = System.nanoTime();
            var sign = block.newBlockEntity(BlockPos.ZERO, cell.state());
            sign.setLevel(level);
            sign.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, cell.nbt()));
            last = System.nanoTime() - at;
            if (round == 0) {
                first = last;
            }
        }
        LOGGER.info("预热告示牌：头一遍 {} µs，第 {} 遍 {} µs，共 {} ms", first / 1_000, SIGN_ROUNDS, last / 1_000,
                (System.nanoTime() - began) / 1_000_000);
    }

    /**
     * 摘兴趣点的原版路径先在后台走一遍：{@code PoiManager.remove}、{@code getType} 和 {@code PoiSection.remove}
     * 里的 lambda 头一回调用才连，压在主线程上一刻多 2–3 ms（12-11 整仓：丘陵擂台一刻 3.79 ms，采样两次都停在这里）。
     * 兴趣点记在一段不挂世界的 {@code PoiSection} 上；管理器那两处只查世界顶外面的一格，原版看出界就返回空，不读也不改存档。
     */
    static void points(net.minecraft.world.level.Level level) {
        try {
            var type = net.minecraft.world.entity.ai.village.poi.PoiTypes
                    .forState(net.minecraft.world.level.block.Blocks.BELL.defaultBlockState()).orElseThrow();
            var section = new net.minecraft.world.entity.ai.village.poi.PoiSection(() -> { });
            section.add(BlockPos.ZERO, type);
            section.getType(BlockPos.ZERO);
            section.remove(BlockPos.ZERO);
            if (level instanceof net.minecraft.server.level.ServerLevel server) {
                var outside = new BlockPos(0, server.getMaxY() + 64, 0);
                server.getPoiManager().getType(outside);
                server.getPoiManager().remove(outside);
            }
        } catch (Throwable error) {
            LOGGER.warn("预热摘兴趣点没走通", error);
        }
    }

    /**
     * 原版登记计划刻的路径先在后台走一遍：整地清掉树叶旁边的方块时，邻近树叶会登记计划刻，
     * {@code LevelTicks} 的回调头一回调用 {@code ScheduledTick.equals}，JVM 当场连方法句柄，
     * 压在主线程上一小件就 3 ms 多（12-11 两趟整仓：丘陵擂台一刻 3.65、4.56 ms，采样都停在这里）。
     * 记在一份不挂世界的登记表上；触发时刻一半越来越早、一半靠后，比出相同和不同的两条路都走到。
     */
    static void ticks() {
        try {
            var ticks = new net.minecraft.world.ticks.LevelTicks<Block>(chunk -> true);
            ticks.addContainer(new net.minecraft.world.level.ChunkPos(0, 0), new net.minecraft.world.ticks.LevelChunkTicks<>());
            for (int i = 0; i < 256; i++) {
                ticks.schedule(new net.minecraft.world.ticks.ScheduledTick<>(net.minecraft.world.level.block.Blocks.OAK_LEAVES,
                        new BlockPos(i & 15, i >> 4, 0), i % 2 == 0 ? 1000 - i : 5000 + i, i));
            }
        } catch (Throwable error) {
            LOGGER.warn("预热计划刻没走通", error);
        }
    }

    /**
     * 原版铺设热路径先在后台跑热（12-07 丘陵 GameTest：类都预载了，单刻还有 5–18 ms）。
     * <ul>
     * <li>区块格子的调色板扩容（{@code PalettedContainer.onResize/copyFrom}）：新服、平地测试世界里没生成过地形，
     * 这段代码还是解释执行，一次扩容 3–4 ms；造一些不挂世界的区块段反复填不同方块，让 JIT 编译好。
     * 正常存档开服时地形生成早把它跑热了，这里只是不靠运气。</li>
     * <li>告示牌读字：挂在服务端世界上才走 {@code ResolutionContext}/{@code ComponentUtils.resolve}，
     * 不挂世界的预读走不到，这里直接走一遍。</li>
     * <li>摘兴趣点时 {@code PoiSection.remove} 头一回调 {@code LogUtils.defer} 载类。</li>
     * </ul>
     */
    static void vanilla(RegistryAccess registries) {
        long began = System.nanoTime();
        try {
            ComponentUtils.resolve(ResolutionContext.create(null), Component.literal("预热"));
        } catch (Throwable error) {
            LOGGER.debug("预热告示牌读字没走通", error);
        }
        try {
            // 找门要用的原版类（12-08 客栈复测：头一回 Groundwork.doors 当场转换、定义 DoorBlock 一族，单刻 7.8 ms）。
            net.minecraft.world.level.block.Blocks.OAK_DOOR.defaultBlockState()
                    .getValue(net.minecraft.world.level.block.DoorBlock.HALF);
        } catch (Throwable ignored) {
            // 少一个不碍事
        }
        try {
            com.mojang.logging.LogUtils.defer(() -> "预热").toString();
        } catch (Throwable ignored) {
            // 少一个不碍事
        }
        int filled = 0;
        try {
            var states = new ArrayList<BlockState>();
            for (BlockState state : Block.BLOCK_STATE_REGISTRY) {
                states.add(state);
                if (states.size() == 1024) {
                    break;
                }
            }
            var factory = PalettedContainerFactory.create(registries);
            // 12-08 丘陵 GameTest：只造 48 段时扩容还是 3–4 ms 一次——扩容次数太少，JIT 没把 copyFrom 当方法编译。
            // 每段只在前几格落不同方块，种数 2–64 轮换（隔几段到 300 种走全局调色板），扩容几千次，每次都整段拷 4096 格。
            long early = 0;
            long late = 0;
            int rounds = 3000;
            for (int round = 0; round < rounds; round++) {
                long at = System.nanoTime();
                var section = new LevelChunkSection(factory);
                int kinds = round % 25 == 24 ? Math.min(states.size(), 300) : 2 + (round * 7) % 63;
                for (int i = 0; i < kinds; i++) {
                    section.setBlockState(i & 15, (i >> 8) & 15, (i >> 4) & 15, states.get((i * 31 + round) % states.size()), false);
                    filled++;
                }
                long spent = System.nanoTime() - at;
                if (round < 100) {
                    early += spent;
                } else if (round >= rounds - 100) {
                    late += spent;
                }
            }
            LOGGER.info("预热区块调色板：头 100 段平均 {} µs，末 100 段平均 {} µs", early / 100_000, late / 100_000);
        } catch (Throwable error) {
            LOGGER.debug("预热区块调色板没走通", error);
        }
        LOGGER.info("预热原版铺设路径：落了 {} 格，用了 {} ms", filled, (System.nanoTime() - began) / 1_000_000);
    }
}
