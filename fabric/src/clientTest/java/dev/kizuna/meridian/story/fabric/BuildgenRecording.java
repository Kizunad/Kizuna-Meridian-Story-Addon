package dev.kizuna.meridian.story.fabric;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 建筑落地摸底（任务 BUILDGEN）：给 {@code -PstoryScene=buildgen -PstoryBuildgen=种子,…} 才跑。
 * 每个种子建一个真实主世界，每种剧情建筑放五处以上，记落地（悬空、埋门窗、半截树、压水、边缘落差）和铺设耗时，逐处拍一张斜俯视图。
 * 药崖、山洞、古庙、客栈和藏货处自己量地，落成走铺设引擎分刻；剑冢、擂台、江湖布局、清江渡走各自的逐刻施工，耗时按真实施工刻量。
 * 调试入口放置，不查新地（新地规矩只管正式选址）。报告 {@code buildgen-<标签>.tsv} 写在运行目录。
 */
public final class BuildgenRecording implements FabricClientGameTest {
    static final String SCENE = "buildgen";
    private static final String SEEDS = "meridian.story.buildgen";
    private static final String LABEL = "meridian.story.buildgen.label";
    private static final int WANT = 5;
    private static final int TRIES = 60;
    private static final int LIMIT = 12;
    private static final int SETTLE = 40;
    private static final int CHUNK_TIMEOUT = 400;
    private static final int ENGINE_TIMEOUT = 24000;
    private static final double GOLDEN = 2.399963;
    private static final String COLD = "冷读ms";

    /** 一处的耗时：冷读 NBT（只在这种建筑头一处记）、铺设总耗、动工刻数、最慢一刻（毫秒）。 */
    private record Timing(double cold, double total, int ticks, double worst) {
        String text() {
            return String.format("%.1f\t%.1f\t%d\t%.1f", cold, total, ticks, worst);
        }
    }

    /** 铺设时间账（Paving 统计）：每处客栈一行、整个江湖布局一行；墙钟含 GC 停顿，CPU 只算主线程自己干的活。 */
    private static final StringBuilder PAVING = new StringBuilder("种子\t段\t动工刻\t最慢一刻墙钟ms\t最慢一刻CPUms\t铺设总ms\n");
    private static long seedNow;

    private static void paving(String what, Paving.Stats stats) {
        PAVING.append(seedNow).append('\t').append(what).append('\t').append(stats.ticks()).append('\t')
                .append(String.format("%.2f\t%.2f\t%.1f", stats.worstTickMillis(), stats.worstTickCpuMillis(), stats.totalMillis()))
                .append('\n');
    }

    /** 一处放好的建筑：审计用的格子、画面中心和机位半径。 */
    private record Placed(String kind, BlockPos where, SiteAudit.Building building, Timing timing, int reach, String note) { }

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!SCENE.equals(System.getProperty("meridian.story.scene"))) {
            return;
        }
        String label = System.getProperty(LABEL, "run");
        StringBuilder report = new StringBuilder("种子\t种类\t序号\t位置\t" + SiteAudit.Report.header()
                + "\t冷读ms\t铺设总ms\t动工刻\t最慢一刻ms\t备注\n");
        StringBuilder cold = new StringBuilder("种子\t模板\t冷读NBT ms\n");
        for (String seed : System.getProperty(SEEDS, "").split(",")) {
            long value = Long.parseLong(seed.trim());
            seedNow = value;
            try (var world = context.worldBuilder().setUseConsistentSettings(false)
                    .adjustSettings(settings -> settings.setSeed(Long.toString(value))).create()) {
                world.getConnection().waitForChunksRender();
                prepare(context, world);
                var host = world.getServer();
                host.computeOnServer(server -> coldReads(server.overworld(), value, cold, label.startsWith("after")));
                List<Placed> placed = new ArrayList<>();
                BlockPos spawn = host.computeOnServer(server -> server.overworld().getRespawnData().globalPos().pos());
                // 标签带 only-jianghu / only-inn：只量这一类（复测单刻卡顿用），不拍图。
                boolean only = label.contains("only-");
                if (!only) {
                    placed.addAll(props(context, host, spawn));
                    placed.addAll(graves(context, host, spawn));
                    placed.addAll(inns(context, host, spawn));
                    placed.addAll(leitai(context, host, spawn));
                }
                if (label.contains("only-inn")) {
                    placed.addAll(inns(context, host, spawn));
                }
                if (!only || label.contains("only-jianghu")) {
                    placed.addAll(jianghu(context, host, spawn));
                }
                var counts = new LinkedHashMap<String, Integer>();
                for (var site : placed) {
                    int number = counts.merge(site.kind(), 1, Integer::sum) - 1;
                    var audit = host.computeOnServer(server -> SiteAudit.audit(server.overworld(), site.building()));
                    report.append(value).append('\t').append(site.kind()).append('\t').append(number).append('\t')
                            .append(site.where().toShortString()).append('\t').append(audit.row()).append('\t')
                            .append(site.timing().text()).append('\t').append(site.note()).append('\n');
                    // 明细不进表（太长），打进日志：悬空列、被切的树、陡边各在哪，好查原因。
                    if (!audit.detail().isEmpty()) {
                        System.out.println("BUILDGEN-DETAIL " + value + " " + site.kind() + "#" + number + " "
                                + site.where().toShortString() + "：" + audit.detail());
                    }
                    save(label, report, cold, false);
                }
                // 画面慢（软件渲染一张近一分钟）：只给头一个种子的每种建筑拍头一处，表是全的。
                var shot = new java.util.HashSet<String>();
                if (!only && seed.trim().equals(System.getProperty(SEEDS, "").split(",")[0].trim())) {
                    for (var site : placed) {
                        if (shot.add(site.kind())) {
                            shoot(context, world, value + "-" + site.kind(), site.where(), site.reach());
                        }
                    }
                }
            }
        }
        save(label, report, cold, true);
    }

    /** 数据先落盘：后面的画面再慢或出岔子，表也在。 */
    private static void save(String label, StringBuilder report, StringBuilder cold, boolean done) {
        try {
            Files.writeString(Path.of("buildgen-" + label + ".tsv"), report.toString());
            Files.writeString(Path.of("buildgen-cold-" + label + ".tsv"), cold.toString());
            Files.writeString(Path.of("buildgen-paving-" + label + ".tsv"), PAVING.toString());
            // 运行目录跑完可能被清掉：三份报告也打进日志（kz-logs 留档），开头标 BUILDGEN-TSV 好捞。
            System.out.println("BUILDGEN-TSV buildgen-" + label + ".tsv\n" + report
                    + "\nBUILDGEN-TSV buildgen-cold-" + label + ".tsv\n" + cold
                    + "\nBUILDGEN-TSV buildgen-paving-" + label + ".tsv\n" + PAVING + "\nBUILDGEN-TSV end");
            if (done) {
                Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
            }
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static void prepare(ClientGameTestContext context, TestSingleplayerContext world) {
        var host = world.getServer();
        host.runCommand("gamerule spawn_monsters false");
        host.runCommand("time set noon");
        host.runCommand("weather clear");
        host.runCommand("gamemode spectator @a");
        context.runOnClient(client -> {
            client.gui.setScreen(null);
            if (!client.gui.hud.isHidden()) {
                client.gui.hud.toggle();
            }
        });
    }

    private static final List<String> TEMPLATES = List.of("herb_ledge", "heritage_cave", "deserted_temple", "sword_grave",
            "leitai", "road_inn", "road_cache", "jianghu/hui_zhan", "jianghu/mingting_hui", "jianghu/river_training",
            "jianghu/baiwei_guan", "jianghu/cave_terrace", "jianghu/pavilion_stone_pavilion", "jianghu/pavilion_tea_stall",
            "jianghu/pavilion_horse_waystation", "jianghu/shrine_qingxi", "jianghu/shrine_shankou",
            "jianghu/shrine_zhuying", "qingjiang/dock_piers", "qingjiang/duxing", "qingjiang/chuanhu_shacks",
            "qingjiang/fishing_sampan");

    /**
     * 每个模板头一回读 NBT 要多久；改前量完从缓存里撤掉，后面各处施工时照旧在刻里冷读，看得到真实的最慢一刻。
     * 改后（标签以 after 开头）开服已预读，不撤，量到的就是缓存命中的耗时。
     */
    private static boolean coldReads(ServerLevel level, long seed, StringBuilder out, boolean preloaded) {
        var manager = level.getStructureManager();
        for (String path : TEMPLATES) {
            var id = Identifier.fromNamespaceAndPath("meridian_story", path);
            long began = System.nanoTime();
            manager.get(id);
            out.append(seed).append('\t').append(path).append('\t')
                    .append(String.format("%.1f", (System.nanoTime() - began) / 1e6)).append('\n');
            if (!preloaded) {
                manager.remove(id);
            }
        }
        return true;
    }

    // ---- 药崖、山洞、古庙：自己量地，落成走铺设引擎 ----

    private static BlockPos spot(BlockPos spawn, int kind, int attempt) {
        double angle = attempt * GOLDEN + kind * 1.1;
        int radius = 220 + 75 * attempt + 31 * kind;
        return spawn.offset((int) Math.round(Math.cos(angle) * radius), 0, (int) Math.round(Math.sin(angle) * radius));
    }

    private static List<Placed> props(ClientGameTestContext context, net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext host,
                                      BlockPos spawn) {
        var ids = List.of(HerbLedge.TEMPLATE, MountainRetreats.TEMPLATE, FateSites.TEMPLE);
        List<Placed> out = new ArrayList<>();
        for (int kind = 0; kind < ids.size(); kind++) {
            Identifier id = ids.get(kind);
            int built = 0;
            for (int attempt = 0; attempt < TRIES && built < WANT; attempt++) {
                var placed = prop(context, host, id, spot(spawn, kind, attempt), built == 0);
                placed.ifPresent(out::add);
                built += placed.isPresent() ? 1 : 0;
                context.waitTick();
            }
        }
        return out;
    }

    /** 量地是摸底自己找地；落成走玩家那条路：登记、清树、整地、门前，排进铺设队分刻做。 */
    private static Optional<Placed> prop(ClientGameTestContext context, net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext host,
                                         Identifier id, BlockPos at, boolean first) {
        String prefix = "buildgen_" + id.getPath();
        double[] cold = {0};
        var landed = new java.util.concurrent.atomic.AtomicBoolean();
        var origin = host.computeOnServer(server -> {
            var level = server.overworld();
            long began = System.nanoTime();
            var shape = EmbeddedTemplate.of(level, id);
            cold[0] = first ? (System.nanoTime() - began) / 1e6 : 0;
            var found = PropSites.survey(level, id, at.getX() - shape.width / 2, at.getZ() - shape.depth / 2, LIMIT);
            found.ifPresent(pos -> {
                Paving.resetStats();
                PropSites.stage(level, id, prefix, pos, ignored -> landed.set(true));
            });
            return found;
        });
        if (origin.isEmpty()) {
            return Optional.empty();
        }
        int waited = 0;
        while (waited++ < ENGINE_TIMEOUT && host.computeOnServer(server -> Paving.busyPrefix(server.overworld(), prefix))) {
            context.waitTick();
        }
        isTrue(waited < ENGINE_TIMEOUT, "%s %d 刻内没铺完", id, ENGINE_TIMEOUT);
        if (!landed.get()) {
            return Optional.empty();
        }
        var stats = host.computeOnServer(server -> Paving.stats());
        paving(id.getPath() + " " + origin.get().toShortString(), stats);
        return Optional.of(host.computeOnServer(server -> {
            var level = server.overworld();
            var shape = EmbeddedTemplate.of(level, id);
            return new Placed(id.getPath(), origin.get().offset(shape.width / 2, 0, shape.depth / 2),
                    SiteAudit.Building.of(cellsAt(level, id, origin.get()), 0, origin.get()),
                    new Timing(cold[0], stats.totalMillis(), stats.ticks(), stats.worstTickMillis()),
                    Math.max(shape.width, shape.depth) + 24, "引擎分刻");
        }));
    }

    private static List<Map.Entry<BlockPos, BlockState>> cellsAt(ServerLevel level, Identifier id, BlockPos origin) {
        List<Map.Entry<BlockPos, BlockState>> cells = new ArrayList<>();
        for (var cell : PropCells.cells(level, id)) {
            cells.add(Map.entry(origin.offset(cell.pos()), cell.state()));
        }
        return cells;
    }

    // ---- 剑冢：逐刻施工，一刻一步 ----

    private static List<Placed> graves(ClientGameTestContext context, net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext host,
                                       BlockPos spawn) {
        List<Placed> out = new ArrayList<>();
        for (int attempt = 0; attempt < TRIES && out.size() < WANT; attempt++) {
            BlockPos at = spot(spawn, 3, attempt);
            int tried = attempt;
            var site = new GraveSite("buildgen/grave-" + attempt);
            double cold = out.isEmpty() ? host.computeOnServer(server -> coldShape(server.overworld())) : 0;
            boolean reserved = host.computeOnServer(server -> site.reserve(server.overworld(),
                    at.offset(-GraveSite.WIDTH / 2, 0, -GraveSite.DEPTH / 2), LIMIT) instanceof EmbeddedTemplate.Plot);
            if (!reserved) {
                context.waitTick();
                continue;
            }
            int ticks = 0;
            double total = 0;
            double worst = 0;
            while (host.computeOnServer(server -> site.anchor().isEmpty()) && ticks < ENGINE_TIMEOUT) {
                double spent = host.computeOnServer(server -> {
                    long began = System.nanoTime();
                    site.advance(server.overworld());
                    return (System.nanoTime() - began) / 1e6;
                });
                total += spent;
                worst = Math.max(worst, spent);
                ticks++;
                context.waitTick();
            }
            isTrue(ticks < ENGINE_TIMEOUT, "剑冢 %d 刻内没建成", ENGINE_TIMEOUT);
            var origin = host.computeOnServer(server -> site.base().orElseThrow());
            var cells = host.computeOnServer(server -> cellsAt(server.overworld(), GraveSite.TEMPLATE, origin));
            out.add(new Placed("sword_grave", origin.offset(GraveSite.WIDTH / 2, 0, GraveSite.DEPTH / 2),
                    SiteAudit.Building.of(cells, 0, origin),
                    new Timing(cold, total, ticks, worst), GraveSite.WIDTH + 24, "一刻一步"));
        }
        return out;
    }

    private static double coldShape(ServerLevel level) {
        long began = System.nanoTime();
        GraveSite.shape(level);
        return (System.nanoTime() - began) / 1e6;
    }

    // ---- 客栈和藏货处：量地后当刻落成 ----

    private static List<Placed> inns(ClientGameTestContext context, net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext host,
                                     BlockPos spawn) {
        List<Placed> out = new ArrayList<>();
        boolean[] coldInn = {true};
        for (int attempt = 0; attempt < TRIES && out.stream().filter(site -> site.kind().equals("road_inn")).count() < WANT; attempt++) {
            BlockPos at = spot(spawn, 5, attempt);
            // 量地是摸底自己找地（会当场生成区块，不算铺设）；落成走引擎：排进铺设队、按时间限分刻铺，藏货处随后分刻找地落成。
            var layout = RoadInns.VARIANTS.get(attempt % RoadInns.VARIANTS.size());
            var origin = host.computeOnServer(server -> {
                var level = server.overworld();
                int west = at.getX() - layout.width() / 2;
                int north = at.getZ() - layout.depth() / 2;
                var floor = RoadInns.survey(level, west, north, layout.width(), layout.depth(), layout.ground(),
                        layout.height(), true);
                if (floor.isEmpty()) {
                    return Optional.<BlockPos>empty();
                }
                var corner = new BlockPos(west, floor.getAsInt() - layout.ground(), north);
                Paving.resetStats();
                RoadInns.get(level).raise(level, corner, layout);
                return Optional.of(corner);
            });
            if (origin.isEmpty()) {
                context.waitTick();
                continue;
            }
            double cold = host.computeOnServer(server -> coldRead(server.overworld(), layout.template(), coldInn));
            int waited = 0;
            while (waited++ < ENGINE_TIMEOUT && host.computeOnServer(server -> {
                var level = server.overworld();
                return Paving.busyPrefix(level, RoadInns.INN_CLAIM) || Paving.busyPrefix(level, RoadInns.CACHE_CLAIM + "-lay")
                        || Paving.busyPrefix(level, RoadInns.CACHE_CLAIM);
            })) {
                context.waitTick();
            }
            isTrue(waited < ENGINE_TIMEOUT, "客栈 %d 刻内没铺完", ENGINE_TIMEOUT);
            var stats = host.computeOnServer(server -> Paving.stats());
            var timing = new Timing(cold, stats.totalMillis(), stats.ticks(), stats.worstTickMillis());
            var corner = origin.get();
            paving("road_inn " + corner.toShortString(), stats);
            out.add(host.computeOnServer(server -> new Placed("road_inn",
                    corner.offset(layout.width() / 2, layout.ground(), layout.depth() / 2),
                    SiteAudit.Building.of(cellsAt(server.overworld(), layout.template(), corner), layout.ground(), corner),
                    timing, layout.width() + 24, "引擎分刻（含藏货处）")));
            var cache = host.computeOnServer(server -> RoadInns.get(server.overworld()).cacheNear(corner));
            cache.ifPresent(cacheOrigin -> out.add(host.computeOnServer(server -> new Placed("road_cache",
                    cacheOrigin.offset(RoadInns.CACHE_SIZE / 2, 0, RoadInns.CACHE_SIZE / 2),
                    SiteAudit.Building.of(cellsAt(server.overworld(), RoadInns.CACHE, cacheOrigin), 0, cacheOrigin),
                    new Timing(0, 0, 0, 0), 30, "随客栈计时"))));
        }
        return out;
    }

    private static double coldRead(ServerLevel level, Identifier id, boolean[] first) {
        if (!first[0]) {
            return 0;
        }
        first[0] = false;
        long began = System.nanoTime();
        level.getStructureManager().get(id);
        return (System.nanoTime() - began) / 1e6;
    }

    // ---- 擂台：引擎自己逐刻整地、落模板 ----

    private static List<Placed> leitai(ClientGameTestContext context, net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext host,
                                       BlockPos spawn) {
        List<Placed> out = new ArrayList<>();
        for (int attempt = 0; attempt < TRIES && out.size() < WANT; attempt++) {
            BlockPos at = spot(spawn, 4, attempt);
            var reserved = host.computeOnServer(server -> {
                var level = server.overworld();
                var west = at.getX() - LeitaiPlot.WIDTH / 2;
                var north = at.getZ() - LeitaiPlot.DEPTH / 2;
                var survey = LeitaiPlot.survey(level, west, north, Rotation.NONE);
                if (survey instanceof LeitaiPlot.Fit fit) {
                    long village = fit.plot().origin().asLong();
                    LeitaiSites.get(level).reserve(level, village, new BoundingBox(fit.plot().origin()), fit.plot().origin(),
                            fit.plot().rotation());
                    return Optional.of(fit.plot());
                }
                return Optional.<LeitaiPlot>empty();
            });
            if (reserved.isEmpty()) {
                context.waitTick();
                continue;
            }
            var plot = reserved.get();
            long village = plot.origin().asLong();
            int waited = 0;
            while (waited++ < ENGINE_TIMEOUT && !host.computeOnServer(server -> LeitaiSites.get(server.overworld())
                    .siteOf(village).orElseThrow().phase() == LeitaiSites.Phase.BUILT)) {
                context.waitTick();
            }
            isTrue(waited < ENGINE_TIMEOUT, "擂台 %d 刻内没建成", ENGINE_TIMEOUT);
            var clock = host.computeOnServer(server -> LeitaiSites.get(server.overworld()).siteOf(village).orElseThrow().clock());
            var cells = host.computeOnServer(server -> leitaiCells(server.overworld(), plot));
            out.add(new Placed("leitai", plot.origin().offset(plot.spanX() / 2, 0, plot.spanZ() / 2), SiteAudit.Building.of(cells, 0, plot.origin()),
                    new Timing(0, clock.totalMillis(), clock.ticks(), clock.worstMillis()), 60, "引擎逐刻"));
        }
        return out;
    }

    private static List<Map.Entry<BlockPos, BlockState>> leitaiCells(ServerLevel level, LeitaiPlot plot) {
        List<Map.Entry<BlockPos, BlockState>> cells = new ArrayList<>();
        for (var cell : PropCells.cells(level, LeitaiPlot.TEMPLATE)) {
            cells.add(Map.entry(plot.world(cell.pos()), cell.state().rotate(plot.rotation())));
        }
        return cells;
    }

    // ---- 江湖布局和清江渡：引擎自己按区块铺 ----

    private static List<Placed> jianghu(ClientGameTestContext context, net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext host,
                                        BlockPos spawn) {
        List<Placed> out = new ArrayList<>();
        int waited = 0;
        while (waited++ < ENGINE_TIMEOUT && !host.computeOnServer(server -> JianghuLayout.get(server.overworld()).planned()
                && !JianghuLayout.get(server.overworld()).pieces().isEmpty())) {
            context.waitTick();
        }
        isTrue(waited < ENGINE_TIMEOUT, "江湖布局 %d 刻内没定下来", ENGINE_TIMEOUT);
        host.runOnServer(server -> Paving.resetStats());
        // 像玩家走近那样把各件的区块备出来（后台生成），引擎看到区块载入了才铺。
        waited = 0;
        while (waited++ < ENGINE_TIMEOUT && !host.computeOnServer(server -> {
            var level = server.overworld();
            var layout = JianghuLayout.get(level);
            boolean busy = false;
            for (var piece : layout.pieces()) {
                if (!piece.done() && !piece.abandoned) {
                    FreshGround.request(level, piece.reach());
                    busy = true;
                }
            }
            var ferry = QingjiangFerry.get(level);
            if (layout.ferry().isPresent() && ferry.site().isEmpty()) {
                FreshGround.request(level, layout.ferry().get().bounds().inflatedBy(JianghuLayout.SETTLE_REACH));
                busy = true;
            }
            return !busy;
        })) {
            context.waitTick();
        }
        isTrue(waited < ENGINE_TIMEOUT, "江湖布局 %d 刻内没铺完", ENGINE_TIMEOUT);
        paving("jianghu+qingjiang", host.computeOnServer(server -> Paving.stats()));
        var pieces = host.computeOnServer(server -> JianghuLayout.get(server.overworld()).pieces());
        Map<String, Integer> numbers = new LinkedHashMap<>();
        for (var piece : pieces) {
            if (piece.abandoned) {
                continue;
            }
            var cells = host.computeOnServer(server -> {
                var level = server.overworld();
                var build = JianghuBuild.of(level.getStructureManager(), JianghuPlan.template(piece.plan.variant()),
                        piece.plan.origin(), piece.plan.rotation(), piece.ground(), piece.apron());
                return build.placedCells();
            });
            var box = piece.box();
            var center = JianghuPlan.centre(box);
            String kind = piece.plan.kind().equals(JianghuPlan.Piece.SITE) ? "jianghu_" + piece.plan.variant()
                    : "jianghu_" + piece.plan.kind();
            numbers.merge(kind, 1, Integer::sum);
            out.add(new Placed(kind, center.atY(piece.plan.origin().getY() + piece.ground()),
                    SiteAudit.Building.of(cells, piece.ground(), piece.plan.origin()),
                    new Timing(piece.prepared / 1e6, piece.nanos / 1e6, piece.ticks, piece.slowest / 1e6),
                    Math.max(box.getXSpan(), box.getZSpan()) + 30, piece.plan.variant()));
        }
        var ferry = host.computeOnServer(server -> QingjiangFerry.get(server.overworld()).site());
        if (ferry.isPresent()) {
            var site = ferry.get();
            var parts = host.computeOnServer(server -> {
                var level = server.overworld();
                var builds = QingjiangFerry.builds(level.getStructureManager(), site);
                var list = new ArrayList<SiteAudit.Building>();
                for (int i = 0; i < builds.size(); i++) {
                    var building = SiteAudit.Building.of(builds.get(i).placedCells(), QingjiangFerry.GROUND, site.origin());
                    // 码头和小舢板立在水里，桩脚不算悬空：只留格子，不查地基。
                    list.add(i == 0 || i == 3 ? new SiteAudit.Building(building.cells(), Map.of()) : building);
                }
                return list;
            });
            var ferryClock = host.computeOnServer(server -> {
                var data = QingjiangFerry.get(server.overworld());
                return new Timing(0, data.nanos / 1e6, 0, data.slowest / 1e6);
            });
            out.add(new Placed("qingjiang_ferry", JianghuPlan.centre(site.bounds()), SiteAudit.Building.merge(parts), ferryClock,
                    80, "引擎按区块"));
        }
        return out;
    }

    private static void shoot(ClientGameTestContext context, TestSingleplayerContext world, String name, BlockPos subject,
                              int reach) {
        BlockPos eye = subject.offset(reach / 2, reach * 3 / 4, reach);
        float yaw = (float) Math.toDegrees(Math.atan2(-(subject.getX() - eye.getX()), subject.getZ() - eye.getZ()));
        world.getServer().runCommand("tp @a " + eye.getX() + " " + eye.getY() + " " + eye.getZ() + " " + yaw + " 40");
        try {
            context.waitFor(client -> client.level != null
                    && client.level.getChunkSource().hasChunk(eye.getX() >> 4, eye.getZ() >> 4)
                    && client.level.getChunkSource().hasChunk(subject.getX() >> 4, subject.getZ() >> 4), CHUNK_TIMEOUT);
        } catch (AssertionError timeout) {
            System.out.println("buildgen：" + name + " 的区块没到客户端，跳过截图");
            return;
        }
        context.waitTicks(SETTLE);
        world.getConnection().waitForChunksRender();
        context.takeScreenshot(name);
    }
}
