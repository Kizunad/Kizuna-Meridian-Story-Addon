package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.core.BodySnapshot;
import dev.kizuna.meridian.human.server.HumanOpening;
import dev.kizuna.meridian.protocol.pb.BodyMessages.Realm;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.fabric.TechniqueScrollItem;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.ModuleKind;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueDefinition;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueVolume;
import dev.kizuna.meridian.technique.server.TechniqueBinder;
import dev.kizuna.meridian.technique.server.TechniqueService.VolumeAccess;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

/**
 * 给玩家的卷不许是废纸：物品标签写的给卷名单、签池、慕名行商带的货里，不许有一卷是现在谁都用不了的
 * （《疾息吐纳》要肝、胆经，化元才开得了，而化元到不了；12-26 之前它还在路边伤者和镖师的名单里）。
 *
 * <p>「现在开得了哪些脉」不写死：境界取 /meridian body realm 补得出的最高一层，经脉取人体开脉规则里这一层开得了的，
 * 全给一名真玩家开上，再拿他的身体去问功法库。装配里所有附属的标签都在查的范围内。</p>
 */
public final class ScrollGiftGameTest {
    private static final int TIMEOUT = 600;
    /** 全部卷轴的总目录，不是给卷的名单。 */
    private static final Identifier CATALOGUE = Identifier.parse("meridian_technique:scrolls");

    @GameTest(maxTicks = TIMEOUT)
    public void noListHandsOutAScrollNobodyCanUse(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        PhysiqueGameTest.choose(test, person, PhysiqueScene.ORDINARY)
                .thenWaitUntil(() -> test.assertTrue(TechniqueFabric.service()
                        .observe(person.player().getUUID()).isPresent(), "等待身体"))
                .thenExecute(() -> {
                    var player = person.player();
                    var body = farthest(test, player);
                    var lists = lists(player);
                    test.assertTrue(lists.containsKey(FallenCultivator.SCROLLS.location().toString())
                                    && lists.containsKey(StoryScrolls.pool(StoryScrolls.ESCORT_GUARD).location().toString())
                                    && !lists.get("签池").isEmpty() && !lists.get("慕名行商").isEmpty(),
                            "给卷的名单没收全：" + lists.keySet());
                    var wasted = new TreeSet<String>();
                    lists.forEach((list, volumes) -> volumes.stream().filter(volume -> wasted(player, body, volume))
                            .forEach(volume -> wasted.add(list + " 的 " + volume.getId())));
                    test.assertTrue(wasted.isEmpty(), "给玩家的卷现在谁都用不了：" + wasted);
                    person.close();
                }).thenSucceed();
    }

    /** 把这名玩家推到现在到得了的最远处：最高一层境界，这一层开得了的经脉全开。 */
    private static BodySnapshot farthest(GameTestHelper test, ServerPlayer player) {
        var realm = reachable(player);
        command(player, "body realm " + realm.name().toLowerCase(Locale.ROOT));
        int opened = 0;
        int closed = 0;
        for (var meridian : new StoryBodies().read(player).orElseThrow().getStructure().getMeridiansList()) {
            if (HumanOpening.minimumRealm(meridian.getId()).getNumber() <= realm.getNumber()) {
                command(player, "opening complete " + meridian.getId());
                opened++;
            } else {
                closed++;
            }
        }
        var body = TechniqueFabric.service().observe(player.getUUID()).orElseThrow().body();
        long open = body.meridianStates().stream().filter(state -> state.opening().stage()
                == dev.kizuna.meridian.core.MeridianOpening.Stage.OPENED).count();
        test.assertTrue(body.realm().name().equals(realm.name()) && open == opened && closed > 0,
                "没推到最远处：境界 " + body.realm() + "，该开 " + opened + " 条，开了 " + open + " 条，开不了的 " + closed);
        return body;
    }

    private static Realm reachable(ServerPlayer player) {
        // 人体能到哪几层，以管理命令补得出的为准，人体仓加了新的一层这里跟着变。
        // 不能先写玩家名再补：玩家名会被当成境界那个词，后面什么都补不出。这里连带补出的选择器和玩家名滤掉。
        var server = player.level().getServer();
        var dispatcher = server.getCommands().getDispatcher();
        var typed = dispatcher.parse("meridian body realm ", server.createCommandSourceStack());
        var offered = dispatcher.getCompletionSuggestions(typed).join().getList().stream()
                .map(suggestion -> suggestion.getText()).toList();
        return Arrays.stream(Realm.values()).filter(realm -> offered.contains(realm.name().toLowerCase(Locale.ROOT)))
                .max(Comparator.comparingInt(Realm::getNumber)).orElseThrow();
    }

    private static Map<String, List<TechniqueVolume>> lists(ServerPlayer player) {
        var lists = new TreeMap<String, List<TechniqueVolume>>();
        BuiltInRegistries.ITEM.getTags().filter(tag -> !tag.key().location().equals(CATALOGUE)).forEach(tag -> {
            var volumes = new ArrayList<TechniqueVolume>();
            tag.forEach(holder -> StoryScrolls.volume(holder.value()).ifPresent(volumes::add));
            if (!volumes.isEmpty()) {
                lists.put(tag.key().location().toString(), volumes);
            }
        });
        lists.put("签池", TechniqueFabric.service().registry().volumes().stream()
                .filter(TechniqueVolume::getDrawPool).toList());
        lists.put("慕名行商", FameVisits.stockable(player).stream().map(TechniqueScrollItem::scroll)
                .map(scroll -> scroll.volume()).toList());
        return lists;
    }

    /** 学不了，或者学了以后没有一式的经脉开得了。 */
    private static boolean wasted(ServerPlayer player, BodySnapshot body, TechniqueVolume volume) {
        var service = TechniqueFabric.service();
        var access = service.volumeAccess(player.getUUID(), volume.getId());
        return access == VolumeAccess.BODY || access == VolumeAccess.UNAVAILABLE
                || volume.getTechniquesList().stream().map(service.registry()::find).flatMap(Optional::stream)
                        .noneMatch(form -> usable(body, form));
    }

    private static boolean usable(BodySnapshot body, TechniqueDefinition form) {
        // 只看境界和要求开着的经脉，不管手里拿什么、真元够不够。
        var meridians = form.getSlotsList().stream()
                .filter(slot -> slot.getModule() == ModuleKind.MERIDIAN && slot.getRequireOpened()).toList();
        var opened = form.toBuilder().clearSlots().addAllSlots(meridians).clearCost().build();
        return TechniqueBinder.bind(body, opened).hasBinding();
    }

    private static void command(ServerPlayer player, String text) {
        var server = player.level().getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),
                "execute as " + player.getScoreboardName() + " run meridian " + text);
    }
}
