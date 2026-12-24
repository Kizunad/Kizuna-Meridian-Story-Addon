package dev.kizuna.meridian.story.fabric;

import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.Util;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 模板 NBT 开服时在后台线程预读并缓存（用户 12-03）：铺设那一刻不再读盘、解压、分格子。
 * 原版的结构模板管理器本来就是并发表，生成线程也在读它；整地要用的「山体形状」（{@link EmbeddedTemplate}）也一并在后台算好。
 */
final class StoryTemplates {
    private static final Logger LOGGER = LoggerFactory.getLogger("meridian_story");
    private static final String NAMESPACE = "meridian_story";
    private static final String SUFFIX = ".nbt";
    private static final String FOLDER = "structure";

    /** 后台读好的模板；预读还在跑时，主线程只用这里有的，没有就等下一刻（不在主线程读盘、也不在原版缓存表上干等）。 */
    private static final java.util.Set<Identifier> LOADED = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static volatile boolean preloading;

    private StoryTemplates() { }

    /** 这份模板现在能在主线程拿：已读好，或者没有在跑的预读（那就照原版当场读）。 */
    static boolean ready(Identifier id) {
        return !preloading || LOADED.contains(id);
    }

    static void register() {
        ServerLifecycleEvents.SERVER_STARTING.register(server -> Util.backgroundExecutor().execute(ClassWarmup::joining));
        ServerLifecycleEvents.SERVER_STARTED.register(StoryTemplates::preload);
        // 数据包重载会清掉原版的模板缓存，重载完再读一遍。
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, resources, success) -> {
            if (success) {
                preload(server);
            }
        });
    }

    /** 本模组的全部模板：后台读，不等；读完记一行日志。 */
    static CompletableFuture<Void> preload(MinecraftServer server) {
        var manager = server.getStructureManager();
        var files = server.getResourceManager().listResources(FOLDER,
                id -> id.getNamespace().equals(NAMESPACE) && id.getPath().endsWith(SUFFIX));
        var ids = new ArrayList<Identifier>();
        for (var file : files.keySet()) {
            String path = file.getPath().substring(FOLDER.length() + 1, file.getPath().length() - SUFFIX.length());
            ids.add(Identifier.fromNamespaceAndPath(NAMESPACE, path));
        }
        long began = System.nanoTime();
        preloading = true;
        var registries = server.registryAccess();
        var level = server.overworld();
        // 先把本模组的类在后台定义好、原版铺设热路径跑热，再读模板；没读完之前主线程不开铺设（见 ready）。
        var classes = CompletableFuture.runAsync(() -> {
            ClassWarmup.classes();
            ClassWarmup.points(level);
            ClassWarmup.ticks();
            ClassWarmup.vanilla(registries);
        }, Util.backgroundExecutor());
        var reads = new ArrayList<CompletableFuture<Long>>();
        for (var id : ids) {
            reads.add(classes.thenApplyAsync(ignored -> read(manager, id, registries, level), Util.backgroundExecutor()));
        }
        return CompletableFuture.allOf(reads.toArray(CompletableFuture[]::new)).whenComplete((ok, error) -> preloading = false)
                .thenRun(() -> {
            long slowest = reads.stream().mapToLong(CompletableFuture::join).max().orElse(0);
            LOGGER.info("模板预读：{} 份，用了 {} ms，最慢一份 {} ms", ids.size(), (System.nanoTime() - began) / 1_000_000,
                    slowest / 1_000_000);
        });
    }

    private static long read(net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager manager,
                             Identifier id, net.minecraft.core.HolderLookup.Provider registries,
                             net.minecraft.world.level.Level level) {
        long began = System.nanoTime();
        var template = manager.get(id);
        if (template.isPresent()) {
            EmbeddedTemplate.warm(id, template.get());
            LeitaiPlot.warm(id, template.get());
            ClassWarmup.entities(template.get(), registries, level);
        }
        LOADED.add(id);
        return System.nanoTime() - began;
    }
}
