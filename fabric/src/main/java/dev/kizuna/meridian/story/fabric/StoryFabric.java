package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.human.fabric.HumanRevivalLines;
import dev.kizuna.meridian.story.server.GraveScabbardRules;
import dev.kizuna.meridian.origin.fabric.Origins;
import dev.kizuna.meridian.peddler.PeddlerVisits;
import dev.kizuna.meridian.story.server.OriginGoals;
import dev.kizuna.meridian.story.server.StoryLine;
import dev.kizuna.meridian.story.server.StoryLine.Kind;
import dev.kizuna.meridian.story.server.StoryProgress;
import dev.kizuna.meridian.technique.server.TechniqueService;
import dev.kizuna.meridian.vanilla.fabric.HitReports;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.Event;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.villager.Villager;
import org.slf4j.LoggerFactory;

public final class StoryFabric implements ModInitializer {
    private static final int INTERVAL = 20;
    /** 剧情推进撞上过「没有功法宿主」、还没恢复的玩家，只为不刷屏。 */
    private final Set<UUID> hostFaults = new HashSet<>();
    private Map<String, StoryLine> lines = Map.of();
    private final Map<UUID, Map<String, String>> shown = new HashMap<>();
    private StoryStore store;
    private StoryRaids raids;
    private GraveVisits graves;
    private RivalVisit rival;
    private LoneStarRoad road;
    private FallenCultivator roadside;
    private StoryDialogue dialogue;
    private FateScenes fate;
    private RoadScrolls roadScrolls;
    private MidnightMarket market;
    private final OriginGoalNotices goals = new OriginGoalNotices();
    /** 城镇地上的传言纸；验收从这里拿。 */
    static RumorPapers papers;
    static FameBoards boards;
    static Nicknames nicknames;
    static TownWhispers whispers;

    @Override
    public void onInitialize() {
        // 打中描述里称他还是称她，只有这里知道。
        HitReports.registerWoman(StorySkins::woman);
        GraveSite.registerCommand();
        LeitaiSites.registerCommand();
        GraveItems.initialize();
        SectItems.initialize();
        CaveTribute.initialize();
        GhostRelics.initialize();
        RumorPapers.initialize();
        TownBoard.initialize();
        CliffFlower.initialize();
        TownSabers.initialize();
        TownStaves.initialize();
        GhostItems.initialize();
        FamePack.initialize();
        FameActs.initialize();
        GraveMood.initialize();
        GraveResolve.initialize();
        GraveScabbardRules.configure(FabricLoader.getInstance().getConfigDir()
                .resolve(GraveScabbardRules.FILE_NAME));
        GrittedCounter.initialize();
        YunxiCombo.register();
        RiverWaves.register();
        RiverElder.register();
        RivalSwordsman.register();
        StoryReactions.register();
        StoryEntrances.register();
        StorySkins.register();
        RivalDuel.register();
        StoryNotables.register();
        StorySeats.load();
        OriginGoalNotices.initialize();
        JianghuBearings.initialize();
        LeftBelongings.register();
        store = new StoryStore();
        StoryKillings.store = store;
        StoryKillings.register();
        StoryTimeline.register(store);
        StoryDivine.register();
        StoryHandover.register();
        StoryChat.guardians = DivineGuardians.register();
        StoryChat.wuxia = new WuxiaRoad(store);
        StoryChat.wuxia.register();
        rival = new RivalVisit(store);
        rival.registerCommand();
        graves = new GraveVisits(store, rival);
        graves.register();
        GraveScabbard.register(store, new StoryBodies());
        road = new LoneStarRoad(store);
        RoadCamps.road = road;
        RoadFootman.register();
        NightCampfire.register();
        roadside = new FallenCultivator(store);
        roadside.register();
        raids = new StoryRaids(store);
        dialogue = new StoryDialogue(store);
        var forge = new GraveForge(store);
        fate = new FateScenes(store);
        fate.register();
        roadScrolls = new RoadScrolls();
        roadScrolls.register();
        StoryPoses.register();
        market = new MidnightMarket(store);
        market.register();
        papers = new RumorPapers(store);
        papers.register();
        nicknames = new Nicknames(store);
        nicknames.register();
        Hearsay.register(store);
        Faces.register(store);
        Breakthroughs.register(store);
        boards = new FameBoards(store);
        boards.register();
        whispers = new TownWhispers(store);
        whispers.register();
        StoryChat.market = market;
        StoryChat.register(dialogue, forge, roadside, fate, rival);
        StoryChat.fame = new FameVisits(store);
        FameVisits.bountyNotice(boards::wanted);
        StoryChat.fame.register();
        StoryEncounterDesk.register(store);
        RiverPageDesk.register(store);
        ConvoyRecordDesk.register(store);
        registerResources();
        PeddlerGreetings.register();
        // 复活虚弱提示里守墓人、孤星各自的三句，和人体的通用句混着抽（用户 12-04 定）。
        for (String origin : List.of("grave_keeper", "lone_star")) {
            var id = Identifier.fromNamespaceAndPath("meridian_story", origin);
            for (int line = 1; line <= 3; line++) {
                // 守墓人头一句说的是腰间那口旧剑，剑不在身上就不说。
                boolean blade = origin.equals("grave_keeper") && line == 1;
                HumanRevivalLines.register(player -> Origins.chosen(player).filter(o -> o.id().equals(id)).isPresent()
                                && (!blade || GraveScabbard.carriesSword(player)),
                        List.of("story.meridian_story.revival.weak." + origin + "." + line));
            }
        }
        Origins.CHOSEN.register((player, origin) -> {
            ready(player, origin.id().toString());
            // 守墓人先去冢前祭扫，首次祭扫过离冢时才问取向（GraveVisits）。
            if (!origin.id().toString().equals(GraveVisits.ORIGIN)) {
                StoryChat.wuxia.chosen(player);
            }
            if (origin.id().toString().equals(OriginGoals.ORDINARY)) {
                HomeVillage.settle(player);
            }
        });
        Origins.READY.register((player, origin) ->
                ready(player, origin.map(value -> value.id().toString()).orElse("")));
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            // 玩家亲手或用箭杀了货郎，记一笔品德；他的担和钱匣照原样掉落。
            if (PeddlerVisits.peddler(entity) && source.getEntity() instanceof ServerPlayer killer) {
                store.change(killer, view -> WuxiaDeeds.killedPeddler(view.progress(), entity.getUUID(),
                        view.facts().ticks()));
            }
            if (entity instanceof ServerPlayer player) {
                StoryChat.wuxia.fell(player);
                rival.leave(player);
                graves.leave(player);
                road.leave(player);
                NightCampfire.leave(player);
                roadside.leave(player);
            }
        });
        var departure = Identifier.parse("meridian_story:before_encounter_departure");
        ServerPlayerEvents.LEAVE.addPhaseOrdering(departure, Event.DEFAULT_PHASE);
        ServerPlayerEvents.LEAVE.register(departure, player -> {
            StoryChat.wuxia.leave(player);
            StoryChat.guardians.leave(player);
            boards.leave(player);
            nicknames.save(player);
            shown.remove(player.getUUID());
            hostFaults.remove(player.getUUID());
            market.leave(player);
            forge.leave(player);
            fate.leave(player);
            road.leave(player);
            NightCampfire.leave(player);
            roadside.leave(player);
            rival.leave(player);
            graves.leave(player);
            goals.leave(player);
            JianghuBearings.leave(player);
            HomeVillage.leave(player);
            GraveScabbard.leave(player);
            store.leave(player);
            dialogue.leave(player);
            StoryChat.leave(player);
        });
        var roadPhase = Identifier.parse("meridian_story:after_encounters");
        ServerTickEvents.END_SERVER_TICK.addPhaseOrdering(Event.DEFAULT_PHASE, roadPhase);
        ServerTickEvents.END_SERVER_TICK.register(roadPhase, server -> {
            server.getPlayerList().getPlayers().forEach(graves::trackPosition);
            server.getPlayerList().getPlayers().forEach(GraveScabbard::watch);
            server.getPlayerList().getPlayers().forEach(HomeVillage::tick);
            LeitaiSites.get(server.overworld()).tick(server.overworld());
            if (server.getTickCount() % VillageFistMaster.STEP == 0) {
                VillageFistMaster.tickHome(server.overworld());
            }
            if (server.getTickCount() % INTERVAL == 0) {
                TempleMarkets.get(server.overworld()).tick(server.overworld());
                server.getPlayerList().getPlayers().forEach(this::guardedTick);
                server.getPlayerList().getPlayers().forEach(JianghuBearings::tick);
            }
        });
        registerInteractions();
        JianghuSitesReader.register();
    }

    private void registerResources() {
        var event = ServerLifecycleEvents.END_DATA_PACK_RELOAD;
        var after = Identifier.parse("meridian_story:after_crisis");
        event.addPhaseOrdering(Identifier.parse("meridian_humanoid:after_origins"), after);
        event.register(after, (server, resources, success) -> {
            if (success) {
                try {
                    load(server);
                } catch (RuntimeException invalid) {
                    LoggerFactory.getLogger("meridian_story").error("保留重载前的剧情定义", invalid);
                }
            }
        });
        ServerLifecycleEvents.SERVER_STARTED.register(this::load);
        // 新世界开局、玩家进来之前给剑冢在出生点外的新地上定址（见 FreshGround）。
        GraveSite.register();
        FreshGround.register();
        Paving.register();
        PropSites.resumeWith(HerbLedge.CLAIM, HerbLedge.TEMPLATE, (level, origin) -> HerbLedge.get(level).register(origin));
        PropSites.resumeWith(MountainRetreats.CLAIM, MountainRetreats.TEMPLATE,
                (level, origin) -> MountainRetreats.get(level).register(level, origin));
        PropSites.resumeWith(FateSites.CLAIM, FateSites.TEMPLE, (level, origin) -> TempleMarkets.get(level)
                .register(origin.offset(FateSites.ALTAR), TempleMarkets.VERSION));
        ServerLifecycleEvents.SERVER_STARTED.register(PropSites::resume);
        ServerLifecycleEvents.SERVER_STARTED.register(RoadInns::resume);
        StoryTemplates.register();
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            lines = Map.of();
            dialogue.clear();
            store.clear();
            goals.clear();
            graves.clear();
            JianghuBearings.clear();
            HomeVillage.clear();
            VillageFistMaster.clear();
            shown.clear();
        });
    }

    private void load(MinecraftServer server) {
        lines = StoryDefinitions.load(server);
        LeitaiSites.configure(LeitaiSettings.load(server));
        GroundSettings.configure(GroundSettings.load(server));
        dialogue.reset();
        fate.definitions(lines.get(FateRoad.LINE));
        server.getPlayerList().getPlayers().forEach(this::tick);
    }

    /** 借村民身子的剧情人物：不做原版的绿宝石买卖（{@code VisitorTradeMixin}）。 */
    public static boolean borrowed(Villager villager) {
        return MarketSigns.cast(villager);
    }

    private void registerInteractions() {
        UseEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            if (player instanceof ServerPlayer owner && owner.isShiftKeyDown() && hand == InteractionHand.MAIN_HAND
                    && entity instanceof LivingEntity actor && dialogue.interact(owner, actor, lines, Kind.TALK)) {
                return InteractionResult.SUCCESS;
            }
            return InteractionResult.PASS;
        });
        AttackEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            if (player instanceof ServerPlayer owner && entity instanceof LivingEntity actor) {
                dialogue.interact(owner, actor, lines, Kind.ATTACK);
            }
            return InteractionResult.PASS;
        });
    }

    private void showChapters(ServerPlayer player, StoryStore.View view) {
        view.progress().getLinesMap().forEach((id, state) -> {
            var line = lines.get(id);
            if (line == null || !line.eligible(view.facts().origin()) || !state.getEnding().isEmpty()) {
                return;
            }
            var chapter = line.chapters().get(state.getChapter());
            if (chapter == null || chapter.notice().isEmpty()) {
                return;
            }
            var history = shown.computeIfAbsent(player.getUUID(), ignored -> new HashMap<>());
            if (!state.getChapter().equals(history.put(id, state.getChapter()))) {
                StoryChat.narrate(player, chapter.notice(), FeudWait.of(player, chapter, view.crisis()));
            }
        });
    }

    private void ready(ServerPlayer player, String origin) {
        store.ready(player, origin);
        if (!lines.isEmpty()) {
            tick(player);
        }
    }

    /**
     * 剧情里请来的人刚生成时功法宿主可能还认不出他，学式会抛 {@link TechniqueService.NoHostException}。
     * 各处已先问宿主再学；这里再兜一层：这名玩家这一刻的剧情作罢、下一刻重来，不让它冒到服务器 tick 外崩服（12-10 冢前陈恪）。
     * 同一名玩家连着出错只在头一次记下整段栈。
     */
    private void guardedTick(ServerPlayer player) {
        try {
            tick(player);
            hostFaults.remove(player.getUUID());
        } catch (TechniqueService.NoHostException notHosted) {
            if (hostFaults.add(player.getUUID())) {
                LoggerFactory.getLogger("meridian_story").error("剧情推进时功法宿主没认领实体，这一刻作罢：{}",
                        player.getScoreboardName(), notHosted);
            }
        }
    }

    private void tick(ServerPlayer player) {
        if (lines.isEmpty() && !StoryRaids.hasWatch(player)) {
            return;
        }
        var initial = store.read(player);
        if (initial.isEmpty()) {
            return;
        }
        var view = initial.get();
        graves.tick(player, view);
        road.tick(player, view, lines.get(LoneStarRoad.LINE));
        NightCampfire.tick(player, view);
        roadside.tick(player, view);
        market.tick(player, view);
        fate.tick(player, view);
        roadScrolls.tick(player, view);
        RiverElder.tick(player, view, store);
        StoryLetters.deliverPending(player, store, view.progress());
        showChapters(player, view);
        if (lines.entrySet().stream().anyMatch(entry -> entry.getValue().eligible(view.facts().origin())
                && entry.getValue().start() == StoryLine.Start.ORIGIN
                && !view.progress().containsLines(entry.getKey()))) {
            store.change(player, current -> StoryProgress.start(current.progress(), lines, current.facts()));
        }
        store.read(player).ifPresent(current -> raids.tick(player, current, lines));
        // 目标进展最后算：读本刻各条线写完以后的进度。
        store.read(player).ifPresent(current -> goals.tick(player, current));
    }
}
